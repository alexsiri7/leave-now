# Walk Recording

## Purpose

The most accurate walk time is one the user has actually walked. For the stops they use most, the app can time the walk from door to platform and use that from then on.

## Requirements

### Requirement: Record a walk to a saved stop

The user SHALL be able to start a timer when leaving and stop it on arrival at a saved stop. Timing SHALL continue while the screen is off or the app is closed.

#### Scenario: Screen off
- GIVEN a recording started 4 minutes ago with the screen off since
- WHEN the user stops it
- THEN the recorded time is 4 minutes

### Requirement: The user decides what a recording changes

After a recording the app SHALL show the time beside the stop's current walk time and SHALL replace the stop's exact walk time only if the user accepts.

#### Scenario: Stopped for coffee
- GIVEN a recording that is far too long
- WHEN the user discards it
- THEN the stop's walk time is unchanged
