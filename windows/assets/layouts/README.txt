Track layout art for the split-photo cards lives here as
<key>.png — a light-line-on-transparent outline from the game's
own track presentation, keyed by the normalised track name
(see tracklayout.go: fuji, imola, interlagos, paul_ricard,
portimao, road_atlanta, sebring, silverstone, …).

Windows v1.3 / Android v1.7 ship with NO layout files: no publicly
published game-presentation outline could be verified, and an
invented or third-party-redrawn outline was not acceptable.
Cards for tracks without a file here use the full car photo.
Dropping a verified <key>.png into this folder (and the matching
layout_<key>.png into the Android drawable-nodpi) enables the
split for that track with no code change.
