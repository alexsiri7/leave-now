# Walk Time

## Purpose

Transit planners assume a coarse walking speed, so they hide departures the user could catch. The app works out how long the user personally takes to reach a stop, from their own pace and the time that stop costs to enter, and everything else in the app relies on that number.

## Requirements

### Requirement: Pace profiles in metres per second

The app SHALL offer three pace profiles, normal, brisk and leisurely, defaulting to 1.45, 1.75 and 1.15 m/s. Exactly one SHALL be active, and the user SHALL be able to change each speed and which one is active.

#### Scenario: First launch
- GIVEN a fresh install
- WHEN the user opens the pace settings
- THEN normal is active at 1.45 m/s

#### Scenario: Switching pace
- GIVEN normal is active
- WHEN the user makes brisk active
- THEN walk times shown afterwards use 1.75 m/s

### Requirement: Walk time from distance, pace and entry overhead

The walk time to a stop SHALL be its walking distance in metres divided by the active pace, plus the stop's entry overhead in seconds. The overhead SHALL default to 0 seconds for bus stops and 90 seconds for Tube stations, and SHALL be editable for each saved stop.

#### Scenario: Bus stop
- GIVEN a bus stop 290 metres away and an active pace of 1.45 m/s
- WHEN the walk time is worked out
- THEN it is 200 seconds

#### Scenario: Tube station
- GIVEN a Tube station 290 metres away with the default overhead and an active pace of 1.45 m/s
- WHEN the walk time is worked out
- THEN it is 290 seconds

### Requirement: Exact walk time overrides the calculation

The user SHALL be able to set an exact door-to-platform walk time on a saved stop. While it is set, it SHALL be used as the whole walk time, with neither pace nor overhead applied. The first walk of a planned journey is the exception: when TfL gives its distance, that is used instead, as `journey-planning` says.

#### Scenario: Home stop with an exact time
- GIVEN a saved stop with an exact walk time of 240 seconds
- WHEN the active pace changes
- THEN the walk time to that stop is still 240 seconds

### Requirement: Straight-line distance is only a fallback

The app SHALL use a street walking distance when it has one. When it has only the straight-line distance, it MUST multiply that by 1.25 before working out the walk time.

#### Scenario: Only coordinates are known
- GIVEN a stop 400 metres away in a straight line and no street distance
- WHEN the walk time is worked out
- THEN it is based on 500 metres
