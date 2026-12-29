# Saved Places

## Purpose

Most trips start or end at the same few addresses. The user keeps them once, under names such as Home and Work, and then picks them instead of typing an address again.

## Requirements

### Requirement: Keep addresses under a name

The user SHALL be able to save any address, stop or place found by a search under a name of their own, change its name or its address, and remove it. Home and Work are fixed places: they SHALL be offered before they are set, MUST NOT be renamed, and are offered as not set again once removed. Names SHALL be unique among saved places, ignoring case, and no other place can be named Home or Work. A new place that the user names Home or Work SHALL be saved as that one if it is not set. Saved places SHALL be separate from saved stops: they have no departures and MUST NOT appear as stops.

#### Scenario: Setting home
- GIVEN Home has not been set
- WHEN the user chooses Home, searches for an address and picks it
- THEN Home is saved with that address, and is still there after the app restarts

#### Scenario: Another place
- GIVEN Home and Work are set
- WHEN the user saves an address as "Gym"
- THEN Gym is listed with Home and Work

#### Scenario: A name that is taken
- GIVEN Work is set
- WHEN the user tries to save another place as "work"
- THEN the app says that the name is taken and saves nothing

#### Scenario: Moving house
- GIVEN Home is set
- WHEN the user changes its address
- THEN journeys planned from Home afterwards start at the new address

#### Scenario: Removing a place
- GIVEN a saved place named "Gym"
- WHEN the user removes it
- THEN it is no longer offered for journeys

### Requirement: Saved places are offered for a journey

Saved places SHALL be listed on the screen that opens the app, Home and Work first, and choosing one there SHALL make it the destination. When the user changes the start or end of a journey, saved places SHALL be offered before anything is typed, ahead of recent places, Home and Work first. Choosing one SHALL settle that end of the journey without a search. Choosing Home or Work before it is set SHALL let the user set it and then use it for that end.

#### Scenario: Opening the app
- GIVEN Home, Work and a place named "Gym" are set
- WHEN the user opens the app
- THEN Home, Work and Gym are listed, in that order

#### Scenario: From home to work
- GIVEN Home and Work are set
- WHEN the user chooses Work as the destination and changes the start to Home
- THEN the options go from Home's address to Work's address, with no search made

#### Scenario: Work is not set yet
- GIVEN Work has not been set
- WHEN the user chooses Work as the end of a journey and picks an address for it
- THEN Work is saved and is the end of that journey

### Requirement: Recent places can be used again and named

The places that the user searched for and chose SHALL be listed below the saved places wherever those are offered, the latest first and each once. Choosing one SHALL settle that end of the journey without a search. On the screen that opens the app, the user SHALL be able to give one a name, which saves it as a place. One that is saved MUST NOT be listed as recent too.

#### Scenario: Going there again
- GIVEN the user searched for the British Museum and went there
- WHEN they open the app again
- THEN the British Museum is listed as recent, and choosing it shows the ways there with no search made

#### Scenario: Naming a recent place
- GIVEN a recent place at 34 Sample Street, and Work not set
- WHEN the user names it "Work"
- THEN Work is saved with that address, and the place is no longer listed as recent

### Requirement: Places are suggested while typing

While the user types in the search for one end of a journey, the app SHALL list the saved and recent places with a word that starts with the text, and below them the stops, addresses and places that TfL finds for it once the user pauses. The user SHALL be able to choose any of them without asking for the search.

#### Scenario: Half a name
- GIVEN a recent place named "British Museum"
- WHEN the user types "mus"
- THEN the British Museum is listed at once, before TfL answers
