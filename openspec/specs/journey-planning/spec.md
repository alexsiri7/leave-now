# Journey Planning

## Purpose

For trips that do not start at a saved stop, TfL's planner leaves out departures it assumes the user cannot reach. The app plans the journey with TfL and then judges it again with the user's own walk time, so earlier departures come back into view. The user can start from or go to any address, now or at a time they choose.

## Requirements

### Requirement: Plan a journey between two places

The user SHALL be able to plan a journey between two places in London, by Tube, bus, Overground, Elizabeth line and DLR, and see each option's legs, times and arrival.

#### Scenario: Planning a trip
- GIVEN a start and an end in London
- WHEN the user plans the journey
- THEN the options are listed with their legs and arrival times

### Requirement: Search finds addresses and stops

When choosing the start or end of a journey, one search SHALL find stops and stations as well as street addresses, postcodes and named places in London. Each result SHALL say what it is well enough to tell it from the others, and choosing it SHALL settle that end of the journey without asking again which place was meant. If only the stops or only the addresses could be looked up, the app SHALL show the ones it has and say what is missing.

#### Scenario: Searching for an address
- GIVEN TfL knows the address the user typed
- WHEN the user searches for it as the end of a journey
- THEN the address is among the results
- AND choosing it makes it the end of the journey

#### Scenario: One name, a station and streets
- GIVEN a name that TfL knows as a station and as streets in two boroughs
- WHEN the user searches for it
- THEN the station and both streets are in one list, and each can be told from the others

#### Scenario: Nothing found
- GIVEN TfL knows no stop, address or place like the text
- WHEN the user searches for it
- THEN the app says that nothing was found, rather than showing an error

#### Scenario: Addresses could not be looked up
- GIVEN TfL answers the search for stops and fails the one for addresses
- WHEN the user searches
- THEN the stops are listed
- AND the app says that addresses could not be looked up

### Requirement: Choose when to travel

The user SHALL be able to plan a journey that leaves now, leaves at a chosen date and time, or arrives by one. Leaving now SHALL be the default for every new journey. A chosen time SHALL be London time, whatever the phone's time zone. The app MUST NOT plan for a time that has passed, and SHALL say so instead. The results SHALL show which time they were planned for, and the user SHALL be able to change it there and plan again with the same start and end.

#### Scenario: Arriving by a time
- GIVEN a start, an end and an arrival time of 09:00 tomorrow
- WHEN the user plans the journey
- THEN TfL is asked for journeys that arrive by 09:00 tomorrow
- AND the results say that they are for arriving by 09:00 tomorrow

#### Scenario: Leaving later
- GIVEN a start, an end and a leave time of 18:30 today, which has not passed
- WHEN the user plans the journey
- THEN TfL is asked for journeys that leave at 18:30 today

#### Scenario: The time has passed
- GIVEN results for leaving at 18:30 today
- WHEN the user plans again at 18:31
- THEN the app says that the time has passed and lets the user choose another

#### Scenario: Phone in another time zone
- GIVEN a phone set to Paris time
- WHEN the user plans to arrive by 09:00
- THEN TfL is asked for journeys that arrive by 09:00 in London

### Requirement: Options are judged against the chosen time

For a journey with a chosen time, each option SHALL show the clock time to leave, worked out with the user's own walk time and buffer, and the day when it is not today. A journey that is only a walk takes no buffer, because there is nothing to miss. An option whose time to leave has passed SHALL be marked as one the user cannot make, also while the results stay open. With a leave time, an option that the user can only catch by leaving before it SHALL be marked as one they cannot catch. With an arrival time, an option that arrives after it SHALL be marked as late, and a journey that is only a walk SHALL be timed to arrive by it at the user's own pace.

#### Scenario: Too early to catch
- GIVEN a leave time of 18:30 and an option whose first bus leaves at 18:36
- WHEN the user's walk time and buffer come to 8 minutes
- THEN the option is marked as one the user cannot catch

#### Scenario: Time to leave has passed
- GIVEN an arrival time of 09:00 today and an option whose first bus leaves at 08:32 and that arrives at 08:55
- WHEN the user's walk time and buffer come to 6 minutes and it is 08:28
- THEN the option is marked as one the user cannot make

#### Scenario: Time to leave tomorrow
- GIVEN an arrival time of 09:00 tomorrow and an option whose first bus leaves at 08:20
- WHEN the user's walk time and buffer come to 6 minutes
- THEN the option says to leave tomorrow at 08:14

#### Scenario: Only a walk
- GIVEN an arrival time of 09:00 and a journey that is only a walk of 870 metres
- WHEN the active pace is 1.45 m/s
- THEN the option says to leave at 08:50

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

For each option of a journey that leaves now, the app SHALL check live departures for the first transit leg and highlight any that leaves earlier than the one TfL chose and that the user can catch with their walk time and buffer. An alarm SHALL be available on it. For a journey with a chosen time the app MUST NOT highlight earlier departures or claim that there are none.

A departure on another line or route of the same mode SHALL count when it calls where the leg ends. A bus on another route counts only if it calls at the stop where TfL's leg ends.

#### Scenario: TfL is too cautious
- GIVEN TfL suggests a bus 12 minutes away, and one on the same route is 7 minutes away
- WHEN the user's walk time and buffer come to 6 minutes
- THEN the earlier bus is highlighted as catchable

#### Scenario: Another line goes there too
- GIVEN TfL suggests a Hammersmith & City line train from King's Cross to Liverpool Street
- WHEN the user can catch an earlier Metropolitan line train that calls at Liverpool Street
- THEN the earlier train is highlighted as catchable

#### Scenario: Planned for later
- GIVEN a journey planned to arrive by 09:00 tomorrow, and a bus on the first leg's route 7 minutes away now
- WHEN its options are shown
- THEN that bus is not highlighted
- AND the app does not say that there is no earlier departure
