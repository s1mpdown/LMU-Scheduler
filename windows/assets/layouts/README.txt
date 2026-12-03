Track layout art for the split-photo cards lives here as
<key>.png — a light-line-on-transparent rendering of a circuit,
keyed by the normalised track name (see tracklayout.go:
fuji, imola, interlagos, paul_ricard, portimao, road_atlanta,
sebring, silverstone, …).

Windows v1.4 / Android v1.8 ship TWO layouts: silverstone.png and
daytona.png. Their source is the JETT Garage trackmap data —
Silverstone's centreline is GPS-derived from the owner's own laps
(the Garage's outline learner), Daytona's is the centreline he
traced — rendered unchanged in shape by
assets-img/make_layouts.py in this repo. No outline is ever
invented: tracks without Garage outline data keep the full car
photo, and join here as the learner captures them.

The matching tracker data (the same centrelines as coordinates)
lives in assets/outlines/<key>.json and drives the Special Event
tracker on both clients.
