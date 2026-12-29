# Maps

## Purpose

Where a journey goes is quicker to see than to read. The app draws it on a map that lives on the phone, so it works without a network and tells nobody where the user is looking.

## Requirements

### Requirement: The map is part of the app

The app SHALL draw its maps of London from map data included in the app, with its styles, fonts and symbols. It MUST NOT request map data from any service.

#### Scenario: No network
- GIVEN the phone has no network
- WHEN the user opens a followed journey
- THEN the map of the area around it is drawn

#### Scenario: A day's use
- GIVEN the app is used to plan a journey and look around its map
- WHEN its own network requests are inspected
- THEN none of them is for map data

### Requirement: The map's source is credited

The app SHALL credit OpenStreetMap contributors where the user can find it from any map.

#### Scenario: Finding the credit
- GIVEN a map is shown
- WHEN the user opens its information
- THEN OpenStreetMap contributors are credited

### Requirement: A map can be moved

The user SHALL be able to drag and zoom every map. On a page that scrolls, a drag that starts on the map SHALL move the map and not the page.

#### Scenario: Dragging the map of a trip
- GIVEN the page of a followed journey, which scrolls
- WHEN the user drags up or down on its map
- THEN the map moves and the page does not

### Requirement: A journey is drawn

The selected journey option SHALL be drawn on a map, leg by leg, in each line's colour, with walks looking different from rides. A leg without a path from TfL SHALL be drawn as a straight line that looks different from a path.

#### Scenario: Two lines
- GIVEN an option that walks to Angel, takes the Northern line to Bank and the DLR to Canary Wharf
- WHEN it is selected
- THEN the walk, the Northern line leg and the DLR leg are drawn, each looking different

#### Scenario: A leg without a path
- GIVEN an option in which TfL gives no path for one leg
- WHEN it is selected
- THEN that leg is a straight line between its ends that looks different from a path, and the other legs are drawn along theirs
