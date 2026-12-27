# Saved Places

## Purpose

Most trips start or end at the same few addresses. The user keeps them once, under names such as Home and Work, and then picks them instead of typing an address again.

## Requirements

### Requirement: Keep addresses under a name

The user SHALL be able to save any address, stop or place found by a search under a name of their own, change its name or its address, and remove it. Home and Work are fixed places: they SHALL be offered before they are set, MUST NOT be renamed, and are offered as not set again once removed. Names SHALL be unique among saved places, ignoring case, and no other place can be named Home or Work, set or not. Saved places SHALL be separate from saved stops: they have no departures and MUST NOT appear as stops.

#### Scenario: Setting home
- GIVEN Home has not been set
- WHEN the user chooses Home, searches for an address and picks it
- THEN Home is saved with that address, and is still there after the app restarts

#### Scenario: Another place
- GIVEN Home and Work are set
- WHEN the user saves an address as "Gym"
- THEN Gym is listed with Home and Work

#### Scenario: A name that is taken
- GIVEN Work has not been set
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

Saved places SHALL be listed on the screen that opens the app, Home and Work first, and choosing one there SHALL make it the destination. When the user changes the start or end of a journey, saved places SHALL be offered before anything is typed, ahead of saved stops, Home and Work first. Choosing one SHALL settle that end of the journey without a search. Choosing Home or Work before it is set SHALL let the user set it and then use it for that end.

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
