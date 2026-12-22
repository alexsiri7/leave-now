# Stops and Departures

## Purpose

The user travels from a handful of familiar places and wants to know which departures they can still catch. The app keeps those stops to hand and shows live TfL departures for each one, judged against the user's own walk time.

## Requirements

### Requirement: Find and save stops

The user SHALL be able to search TfL stops by name, save a result with a name of their own, edit it and remove it. Saved stops SHALL cover bus, Tube, Overground, Elizabeth line and DLR.

#### Scenario: Saving the home stop
- GIVEN a search that returns a bus stop
- WHEN the user saves it as "Home, southbound"
- THEN it appears under that name among the saved stops after the app restarts

### Requirement: Live departures for a stop

For a saved stop the app SHALL list upcoming departures soonest first, each with its line, destination, minutes until it arrives and, where TfL gives one, its platform.

#### Scenario: Opening a stop
- GIVEN TfL predicts three buses at a saved stop
- WHEN the user opens it
- THEN the three buses are listed soonest first

#### Scenario: No predictions
- GIVEN TfL returns no predictions for a stop
- WHEN the user opens it
- THEN the app says there are no live departures, rather than showing an error

### Requirement: Catchable departures are marked

A departure SHALL be marked catchable when its time to arrival is at least the walk time plus the safety buffer. Departures that are not catchable SHALL stay visible and look different.

#### Scenario: Just catchable
- GIVEN a walk time of 200 seconds and a buffer of 60 seconds
- WHEN a bus is 260 seconds away
- THEN it is marked catchable

#### Scenario: Just missed
- GIVEN a walk time of 200 seconds and a buffer of 60 seconds
- WHEN a bus is 259 seconds away
- THEN it is not marked catchable

### Requirement: Failures back off and are visible

When TfL answers with a rate limit or a server error, the app SHALL retry with increasing delays. Until a request succeeds it SHALL show the last known departures with their age, never as if they were live.

#### Scenario: TfL is down
- GIVEN departures were loaded 40 seconds ago
- WHEN the next requests fail with server errors
- THEN the earlier departures stay on screen with their age shown
- AND each retry waits longer than the one before
