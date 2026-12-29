# Maps

## Purpose

Where a stop is, how far the walk is and where a journey goes are quicker to see than to read. The app draws them on a map that lives on the phone, so it works without a network and tells nobody where the user is looking.

## Requirements

### Requirement: The map is part of the app

The app SHALL draw its maps of London from map data included in the app, with its styles, fonts and symbols. It MUST NOT request map data from any service.

#### Scenario: No network
- GIVEN the phone has no network
- WHEN the user opens the saved stops
- THEN the map of the area around them is drawn

#### Scenario: A day's use
- GIVEN the app is used to look around the map, open a stop and plan a journey
- WHEN its own network requests are inspected
- THEN none of them is for map data

### Requirement: The map's source is credited

The app SHALL credit OpenStreetMap contributors where the user can find it from any map.

#### Scenario: Finding the credit
- GIVEN a map is shown
- WHEN the user opens its information
- THEN OpenStreetMap contributors are credited

### Requirement: Saved stops on a map

The screen of saved stops SHALL show them on a map, each at its place with its line or mode, and the user's position when location is allowed. Choosing a stop on the map SHALL open it. Everything on the map SHALL also be reachable from a list that a screen reader can read.

#### Scenario: Opening a stop from the map
- GIVEN a saved stop shown on the map
- WHEN the user taps it
- THEN its departures open

#### Scenario: Location refused
- GIVEN location permission is refused
- WHEN the user opens the saved stops
- THEN they are on the map, without the user's position

### Requirement: The walk to a stop is drawn

An open stop, and an active alarm, SHALL show the walk from the user's position to the stop on the map with its walk time. The walk SHALL follow the streets when TfL gives its path, and otherwise be drawn as a straight line that looks different from a street path. When the position is not known, the stop SHALL be shown without a walk. The map SHALL show the whole walk at once, or the stop when it cannot.

#### Scenario: TfL gives no path
- GIVEN the position is known and TfL's path to the stop could not be read
- WHEN the user opens the stop
- THEN a straight line that looks different from a street path joins the two

#### Scenario: A long walk
- GIVEN the user is in the same city, several kilometres from the stop
- WHEN the user opens the stop
- THEN the map shows the user's position, the stop and the walk between them

#### Scenario: Too far away for the whole walk
- GIVEN the user is in another city, too far away for the map to show the whole walk
- WHEN the user opens the stop
- THEN the map shows the stop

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
