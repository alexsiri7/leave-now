# Walk Time

## Purpose

Transit planners assume a coarse walking speed, so they hide departures the user could catch. The app works out how long the user personally takes to reach a stop, from their own pace and the time that stop costs to enter, and everything else in the app relies on that number.

## Requirements

### Requirement: Pace profiles in metres per second

The app SHALL offer three pace profiles, normal, brisk and leisurely, defaulting to 1.45, 1.75 and 1.15 m/s. Exactly one SHALL be active, and the user SHALL be able to change each speed and which one is active. A speed SHALL be from 0.5 to 3.0 m/s. When the user tries to save another, the app SHALL save nothing and mark the field with the accepted range.

#### Scenario: First launch
- GIVEN a fresh install
- WHEN the user opens the pace settings
- THEN normal is active at 1.45 m/s

#### Scenario: Switching pace
- GIVEN normal is active
- WHEN the user makes brisk active
- THEN walk times shown afterwards use 1.75 m/s

#### Scenario: A slip while typing
- GIVEN the settings are open
- WHEN the user enters 145 as a speed and saves
- THEN nothing is saved, and the field says which speeds are accepted

### Requirement: Walk time from distance, pace and entry overhead

The walk time to a stop SHALL be its street walking distance in metres divided by the active pace, plus the stop's entry overhead in seconds. The overhead SHALL be 90 seconds for Tube stations, and 0 seconds for bus stops and for Overground, Elizabeth line and DLR stations.

#### Scenario: Bus stop
- GIVEN a bus stop 290 metres away and an active pace of 1.45 m/s
- WHEN the walk time is worked out
- THEN it is 200 seconds

#### Scenario: Tube station
- GIVEN a Tube station 290 metres away with the Tube entry overhead and an active pace of 1.45 m/s
- WHEN the walk time is worked out
- THEN it is 290 seconds

#### Scenario: Overground station
- GIVEN an Overground station 290 metres away and an active pace of 1.45 m/s
- WHEN the walk time is worked out
- THEN it is 200 seconds
