# Line Status

## Purpose

A live countdown is misleading when the line itself is in trouble. The user should see a disruption beside the departures and journeys it affects, without opening another app.

## Requirements

### Requirement: Disruption shown where it matters

When TfL reports anything other than good service on a line, the app SHALL show the status and TfL's reason on departures and journeys that use that line. Lines with good service SHALL show nothing.

#### Scenario: Severe delays
- GIVEN TfL reports severe delays on the Victoria line
- WHEN the user views departures at a Victoria line station
- THEN a severe delays badge is shown with TfL's reason

### Requirement: Unknown is not good service

If the status cannot be read, the app MUST NOT imply good service and SHALL show that the status is unavailable.

#### Scenario: Status request fails
- GIVEN the status request fails
- WHEN the user views departures
- THEN the app says line status is unavailable
