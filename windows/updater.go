package main

// In-app updater for the WINDOWS track (JETT Garage pattern, adapted).
//
// The Android app owns the release TAG track (v1.0, v1.1, … via
// /releases/latest), so this updater must NOT compare tags. Instead it
// scans the repo's recent releases' ASSETS for files named
//
//   LMU-Scheduler-Windows-v<version>.exe
//
// parses the version out of the filename, and takes the newest. The
// Windows .exe ships as an extra asset attached to Android-track
// releases (see docs/RELEASING.md), so scanning all releases — not
// just "latest" — is what finds it.
//
// Anonymous, unauthenticated API reads (the repo is public). The
// UPDATE button / tray item checks immediately and ALWAYS answers:
// update offered, "you're on the latest", or a plain failure message.

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
)

// appVersion is this build's version in the Windows track.
const appVersion = "1.4"

const releasesURL = "https://api.github.com/repos/s1mpdown/LMU-Scheduler/releases?per_page=30"
const updateUserAgent = "LMU-Scheduler-Windows (in-app update check)"

var winAssetRe = regexp.MustCompile(`^LMU-Scheduler-Windows-v(\d+)\.(\d+)(?:\.(\d+))?\.exe$`)

type updateInfo struct {
	Version string
	URL     string
	Name    string
}

type checkOutcome int

const (
	checkFailed checkOutcome = iota
	checkCurrent
	checkAvailable
)

type ghRelease struct {
	Draft  bool `json:"draft"`
	Assets []struct {
		Name string `json:"name"`
		URL  string `json:"browser_download_url"`
	} `json:"assets"`
}

// checkForUpdate scans recent releases for the newest Windows asset.
func checkForUpdate() (checkOutcome, *updateInfo) {
	client := &http.Client{Timeout: 20 * time.Second}
	req, err := http.NewRequest("GET", releasesURL, nil)
	if err != nil {
		return checkFailed, nil
	}
	req.Header.Set("User-Agent", updateUserAgent)
	req.Header.Set("Accept", "application/vnd.github+json")
	resp, err := client.Do(req)
	if err != nil {
		return checkFailed, nil
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return checkFailed, nil
	}
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		return checkFailed, nil
	}
	var releases []ghRelease
	if err := json.Unmarshal(body, &releases); err != nil {
		return checkFailed, nil
	}
	var best *updateInfo
	for _, rel := range releases {
		if rel.Draft {
			continue
		}
		for _, a := range rel.Assets {
			m := winAssetRe.FindStringSubmatch(a.Name)
			if m == nil {
				continue
			}
			ver := m[1] + "." + m[2]
			if m[3] != "" {
				ver += "." + m[3]
			}
			if best == nil || isNewerVersion(ver, best.Version) {
				best = &updateInfo{Version: ver, URL: a.URL, Name: a.Name}
			}
		}
	}
	if best == nil || !isNewerVersion(best.Version, appVersion) {
		return checkCurrent, nil
	}
	return checkAvailable, best
}

// isNewerVersion: dotted numeric compare — is remote strictly newer
// than local?
func isNewerVersion(remote, local string) bool {
	r := splitVersion(remote)
	l := splitVersion(local)
	for i := 0; i < len(r) || i < len(l); i++ {
		var rv, lv int
		if i < len(r) {
			rv = r[i]
		}
		if i < len(l) {
			lv = l[i]
		}
		if rv != lv {
			return rv > lv
		}
	}
	return false
}

func splitVersion(v string) []int {
	parts := strings.Split(v, ".")
	out := make([]int, len(parts))
	for i, p := range parts {
		out[i], _ = strconv.Atoi(p)
	}
	return out
}

// applyUpdate downloads the new .exe and swaps it in:
//
//  1. download to "<asset name>.download" next to the running exe
//  2. rename the running exe to "<its name>.old" (Windows allows
//     renaming a running executable; deleting it would not work)
//  3. rename the download to its proper asset name
//  4. launch the new exe; the caller then quits this process
//  5. the new instance deletes the ".old" file on startup
//     (cleanupOldVersions) and re-registers autostart to its own path
//
// Returns started=true when the new build has been launched and this
// process should exit. If the swap is impossible (e.g. the folder is
// not writable), the downloaded file is left next to the exe under its
// proper name and a message explains the manual step.
func applyUpdate(u *updateInfo) (started bool, msg string) {
	exe := exePath()
	if exe == "" {
		return false, "Couldn't locate the running program file."
	}
	dir := filepath.Dir(exe)
	downloadPath := filepath.Join(dir, u.Name+".download")
	finalPath := filepath.Join(dir, u.Name)

	if err := downloadFile(u.URL, downloadPath); err != nil {
		return false, "Update download failed — check your connection and try again."
	}
	if fi, err := os.Stat(downloadPath); err != nil || fi.Size() == 0 {
		_ = os.Remove(downloadPath)
		return false, "Update download failed — the file came down empty."
	}

	oldPath := exe + ".old"
	_ = os.Remove(oldPath)
	if err := os.Rename(exe, oldPath); err != nil {
		// Can't swap in place: leave the new build alongside and let
		// the user run it (it takes over autostart when launched).
		_ = os.Rename(downloadPath, finalPath)
		return false, fmt.Sprintf(
			"Downloaded %s next to the current version (couldn't swap automatically). "+
				"Quit this app and run the new file once — it takes over from there.", u.Name)
	}
	if err := os.Rename(downloadPath, finalPath); err != nil {
		_ = os.Rename(oldPath, exe) // roll back
		return false, "Update failed while swapping files — you're still on v" + appVersion + "."
	}

	cmd := exec.Command(finalPath)
	cmd.Dir = dir
	if err := cmd.Start(); err != nil {
		return false, fmt.Sprintf(
			"%s is downloaded and in place, but couldn't be started. Run it from:\n%s",
			u.Name, finalPath)
	}
	return true, ""
}

func downloadFile(url, dest string) error {
	client := &http.Client{Timeout: 5 * time.Minute}
	req, err := http.NewRequest("GET", url, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", updateUserAgent)
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	f, err := os.Create(dest)
	if err != nil {
		return err
	}
	defer f.Close()
	_, err = io.Copy(f, resp.Body)
	return err
}
