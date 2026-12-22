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

The first walking leg of each option SHALL be shown with the user's own walk time, based on the street distance TfL gives for that leg, in place of TfL's duration.

#### Scenario: Brisk walker
- GIVEN a first leg of 700 metres to a bus stop and an active pace of 1.75 m/s
- WHEN options are shown
- THEN the first walk is shown as 400 seconds

### Requirement: Earlier catchable departures are highlighted

For each option the app SHALL check live departures for the first transit leg and highlight any that leaves earlier than the one TfL chose and that the user can catch with their walk time and buffer. An alarm SHALL be available on it.

#### Scenario: TfL is too cautious
- GIVEN TfL suggests a bus 12 minutes away, and one on the same route is 7 minutes away
- WHEN the user's walk time and buffer come to 6 minutes
- THEN the earlier bus is highlighted as catchable
