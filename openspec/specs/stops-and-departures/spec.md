# Stops and Departures

## Purpose

Live departures for the first ride of a journey are judged against the user's own walk time, so the user sees which upcoming departures they can still catch.

## Requirements

### Requirement: Catchable departures are marked

A departure for a way SHALL be catchable when its time to arrival is at least the walk time plus the safety buffer.

#### Scenario: Just catchable
- GIVEN a walk time of 200 seconds and a buffer of 60 seconds
- WHEN a bus is 260 seconds away
- THEN it is catchable

#### Scenario: Just missed
- GIVEN a walk time of 200 seconds and a buffer of 60 seconds
- WHEN a bus is 259 seconds away
- THEN it is not catchable

### Requirement: Failures back off and are visible

When TfL answers with a rate limit or a server error, the app SHALL retry with increasing delays. Until a request succeeds it SHALL show the last known departures with their age, never as if they were live.

#### Scenario: TfL is down
- GIVEN departures for a way were loaded 40 seconds ago
- WHEN the next requests fail with server errors
- THEN the earlier departures stay on screen with their age shown
- AND each retry waits longer than the one before

### Requirement: A rejected key is not retried

When TfL rejects the user's key as the user plans a journey, or as the page with the ways loads live departures, the app SHALL say so and offer to open the settings. While the page with the ways stays open, it SHALL NOT retry the refresh of live departures or line status that was rejected, because only the user can correct the key.

#### Scenario: Wrong key
- GIVEN the page with the ways is open, and a key that TfL rejects
- WHEN TfL rejects a request for the live departures of a stop
- THEN the app does not go on retrying them
