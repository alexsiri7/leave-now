# Journey Planning

## Purpose

For trips that do not start at a saved stop, TfL's planner leaves out departures it assumes the user cannot reach. The app plans the journey with TfL and then judges it again with the user's own walk time, so earlier departures come back into view.

## Requirements

### Requirement: Plan a journey between two places

The user SHALL be able to plan a journey between two places in London, by Tube, bus, Overground, Elizabeth line and DLR, and see each option's legs, times and arrival.

#### Scenario: Planning a trip
- GIVEN a start and an end in London
- WHEN the user plans the journey
- THEN the options are listed with their legs and arrival times

### Requirement: The first walk uses the user's pace

The first walking leg of each option SHALL be shown with the user's own walk time, based on the street distance TfL gives for that leg, in place of TfL's duration. The entry overhead of the station or stop it leads to SHALL be included. A saved stop's exact walk time MUST NOT replace TfL's distance when TfL gives a first walk.

#### Scenario: Brisk walker
- GIVEN a first leg of 700 metres to a bus stop and an active pace of 1.75 m/s
- WHEN options are shown
- THEN the first walk is shown as 400 seconds

#### Scenario: Walking to a stop saved with an exact time
- GIVEN a first leg of 1,500 metres to a bus stop saved with an exact walk time of 240 seconds, and an active pace of 1.75 m/s
- WHEN options are shown
- THEN the first walk is shown as 858 seconds

### Requirement: Earlier catchable departures are highlighted

For each option the app SHALL check live departures for the first transit leg and highlight any that leaves earlier than the one TfL chose and that the user can catch with their walk time and buffer. An alarm SHALL be available on it.

A departure on another line or route of the same mode SHALL count when it calls where the leg ends. A bus on another route counts only if it calls at the stop where TfL's leg ends.

#### Scenario: TfL is too cautious
- GIVEN TfL suggests a bus 12 minutes away, and one on the same route is 7 minutes away
- WHEN the user's walk time and buffer come to 6 minutes
- THEN the earlier bus is highlighted as catchable

#### Scenario: Another line goes there too
- GIVEN TfL suggests a Hammersmith & City line train from King's Cross to Liverpool Street
- WHEN the user can catch an earlier Metropolitan line train that calls at Liverpool Street
- THEN the earlier train is highlighted as catchable
