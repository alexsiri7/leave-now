#!/usr/bin/env bash
# Makes the app's map of London again, from OpenStreetMap data that Protomaps publishes each day and keeps for a week.
# Needs pmtiles (https://github.com/protomaps/go-pmtiles) and tile-join (Debian and Ubuntu: apt install tippecanoe).
# The map in the repository was made on 2026-12-26 with: scripts/make-map.sh 20261225
# Usage: scripts/make-map.sh <build, as YYYYMMDD from https://maps.protomaps.com/builds/>
set -euo pipefail
cd "$(dirname "$0")/.."

build=${1:?usage: $0 <build, as YYYYMMDD>}
map=app/src/main/assets/map/london.pmtiles
# Everywhere that TfL's lines and buses go, from Reading to Shenfield. The app's code has the same area in MapContent.kt.
area=-1.00,51.22,0.36,51.74

dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT

# Side streets have no names below zoom 14.
pmtiles extract "https://build.protomaps.com/$build.pmtiles" "$dir/all.pmtiles" --bbox="$area" --minzoom=7 --maxzoom=14
# Only what the style in MapStyle.kt draws, which is less than half of it. -pk keeps every tile, however large.
tile-join --quiet --force -pk -o "$dir/london.pmtiles" \
  -l water -l landuse -l roads -l places -y kind -y name \
  -j '{
    "landuse": ["in", "kind", "park", "nature_reserve", "wood", "forest", "cemetery", "golf_course",
      "recreation_ground", "village_green", "garden", "common", "allotments"],
    "roads": ["in", "kind", "highway", "major_road", "minor_road", "path"],
    "places": ["in", "kind", "locality", "neighbourhood", "macrohood"]
  }' "$dir/all.pmtiles"
mv "$dir/london.pmtiles" "$map"
ls -l "$map"
