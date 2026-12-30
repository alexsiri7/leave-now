# Journey Planning

## Purpose

The user wants to get to a place, often by a time. The app asks for those two first, assumes here and now for the rest, and shows different ways to get there so that the user can choose one. TfL's planner leaves out departures it assumes the user cannot reach, so the app judges its journeys again with the user's own walk time, and earlier departures come back into view.

## Requirements

### Requirement: Where to and by when come first

Opening the app with no alarm active and no journey followed SHALL show one screen that asks where the user wants to get to and by when. It SHALL offer a search and the saved places, and the time SHALL be as soon as possible until the user sets one. Settling the destination SHALL plan the journey at once from the current location, with no further step.

#### Scenario: Going home now
- GIVEN Home is set and location is allowed
- WHEN the user opens the app and chooses Home
- THEN the ways to get from the current location to Home, leaving now, are shown

#### Scenario: Being somewhere by a time
- GIVEN a saved place named "Studio" and location allowed
- WHEN the user opens the app, sets the time to 19:00 today and chooses Studio
- THEN the ways that arrive at Studio by 19:00 are shown

#### Scenario: Location refused
- GIVEN location permission is refused
- WHEN the user chooses a destination
- THEN the app keeps it and asks only where the journey starts

### Requirement: An address from another app

The app SHALL be offered by Android when the user opens a location from another app, and for text the user has selected. A place received so SHALL become the destination of a journey from the current location, as soon as possible. Its text SHALL be searched for at once, because opening it asks for that. When a position comes with it, the position SHALL be used without a search. When the search leaves no doubt which place is meant, the ways to get there SHALL be shown directly; otherwise the user SHALL choose among the results. When nothing is found, the search SHALL open with the text in it.

#### Scenario: Location of a calendar event
- GIVEN an address with its full postcode, for which TfL gives one match that agrees with that postcode
- WHEN the user opens it from another app with Leave Now
- THEN the ways to get there from the current location, leaving now, are shown

#### Scenario: More than one match
- GIVEN an address without a postcode, for which TfL gives streets in two boroughs
- WHEN the user opens it from another app with Leave Now
- THEN both are listed, and choosing one shows the ways to get there

#### Scenario: Not an address
- GIVEN the text "Meeting room 3", for which TfL knows nothing
- WHEN the user opens it from another app with Leave Now
- THEN the search is shown with "Meeting room 3" in it, and says that nothing was found

### Requirement: Choose a way to get there

The ways to get to the destination SHALL be shown on one page, each with its time to leave, its arrival and its legs, by Tube, bus, Overground, Elizabeth line, DLR or on foot. When TfL can plan them, they SHALL include a way by bus alone, a way by rail and a way on foot, even when TfL does not rank them among its first. Journeys that take the same lines in the same order SHALL be shown as one way. For a chosen time, a way SHALL offer up to 5 of its journeys that leave closest to its best one, each with when it leaves and arrives, and with an arrival time these SHALL include journeys that arrive up to 15 minutes after it, with how late they are. The first SHALL be selected until the user chooses another. Among the ways that the user can still make, it is the one that lets them leave last and still arrive by the arrival time, or the one that arrives first when there is no arrival time or none arrives by it. If only some ways could be looked up, the app SHALL show those and say that others may be missing.

#### Scenario: Comparing Tube and bus
- GIVEN TfL ranks three Tube journeys first, and can also plan one by bus alone
- WHEN the ways are shown
- THEN the bus is among them with its own time to leave and arrival

#### Scenario: The same lines twice
- GIVEN TfL gives two journeys by the Victoria line alone, 4 minutes apart
- WHEN the ways are shown
- THEN the Victoria line is shown as one way

#### Scenario: The best for an arrival time
- GIVEN an arrival time of 19:00, a way that leaves at 18:24 and arrives at 18:50, and one that leaves at 18:04 and arrives at 18:55
- WHEN the ways are shown
- THEN the one that leaves at 18:24 is first and selected

#### Scenario: A little late is fine
- GIVEN an arrival time of 13:30, and journeys by the same buses that arrive at 13:13 and 13:38
- WHEN the ways are shown
- THEN the user can choose either on that way, and the later one says that it is 8 minutes late
- AND the time to leave, the legs and the alarm are those of the one they chose

#### Scenario: Choosing another
- GIVEN several ways are shown
- WHEN the user chooses the second
- THEN it is selected, and the journey that can be followed from this page is that one

### Requirement: Show one kind of way

The page with the ways SHALL let the user see all of them, only those on foot, only those by bus alone, or only those by train alone. A way that takes both a bus and a train SHALL be only among all of them. The way that can be followed SHALL be one of those shown. When there is none of the chosen kind, the app SHALL say so.

#### Scenario: Bus only
- GIVEN a way by the Victoria line, one by the 73 bus, and one that takes both
- WHEN the user chooses bus only
- THEN only the way by the 73 bus is shown, and it is selected

### Requirement: Only ways that can still be made are shown

A way SHALL disappear from the page once its time to leave has passed, unless the user can still catch another departure for it, which it SHALL then go on with. While ways that leave now are shown, the app SHALL plan them again every minute, from where the user then is if they start at the current location. The ways on the page SHALL stay until TfL has answered, and the way the user chose SHALL stay selected while it is shown. When none is left, the app SHALL say so.

#### Scenario: Too late to leave
- GIVEN a way whose bus leaves at 13:00, and a walk time and buffer of 2 minutes
- WHEN it is 12:59 and no other departure can be caught for it
- THEN the way is not shown

#### Scenario: The page stays open
- GIVEN ways that leave now, planned at 13:00
- WHEN the page is still open at 13:01
- THEN the ways are planned again, and the one that the user chose is still selected

### Requirement: Change the journey where its ways are shown

The page with the ways SHALL show the start, the destination and the time they were planned for. The user SHALL be able to change each of them there, and the app SHALL then plan again without being asked to.

#### Scenario: Starting from somewhere else
- GIVEN the ways from the current location to Work
- WHEN the user changes the start to Home
- THEN the ways from Home to Work are shown, for the same time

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

The user SHALL be able to plan a journey that leaves now, leaves at a chosen date and time, or arrives by one. Leaving now, to arrive as soon as possible, SHALL be the default for every new journey. A chosen time SHALL be London time, whatever the phone's time zone. The hour and the minute SHALL be chosen by spinning them, from a time that is near. The app MUST NOT plan for a time that has passed, and SHALL say so instead. The results SHALL show which time they were planned for, and the user SHALL be able to change it there and plan again with the same start and end.

#### Scenario: Arriving by a time
- GIVEN a start, an end and an arrival time of 09:00 tomorrow
- WHEN the journey is planned
- THEN TfL is asked for journeys that arrive by 09:00 tomorrow
- AND the results say that they are for arriving by 09:00 tomorrow

#### Scenario: Leaving later
- GIVEN a start, an end and a leave time of 18:30 today, which has not passed
- WHEN the journey is planned
- THEN TfL is asked for journeys that leave at 18:30 today

#### Scenario: The time has passed
- GIVEN results for leaving at 18:30 today
- WHEN the journey is planned again at 18:31
- THEN the app says that the time has passed and lets the user choose another

#### Scenario: Phone in another time zone
- GIVEN a phone set to Paris time
- WHEN the user plans to arrive by 09:00
- THEN TfL is asked for journeys that arrive by 09:00 in London

### Requirement: Options are judged against the chosen time

For a journey with a chosen time, each option SHALL show the clock time to leave, worked out with the user's own walk time and buffer, and the day when it is not today. A journey that is only a walk takes no buffer, because there is nothing to miss. With a leave time, an option that the user can only catch by leaving before it SHALL be marked as one they cannot catch. With an arrival time, an option that arrives after it SHALL be marked as late, and a journey that is only a walk SHALL be timed to arrive by it at the user's own pace.

#### Scenario: Too early to catch
- GIVEN a leave time of 18:30 and an option whose first bus leaves at 18:36
- WHEN the user's walk time and buffer come to 8 minutes
- THEN the option is marked as one the user cannot catch

#### Scenario: Time to leave tomorrow
- GIVEN an arrival time of 09:00 tomorrow and an option whose first bus leaves at 08:20
- WHEN the user's walk time and buffer come to 6 minutes
- THEN the option says to leave tomorrow at 08:14

#### Scenario: Only a walk
- GIVEN an arrival time of 09:00 and a journey that is only a walk of 870 metres
- WHEN the active pace is 1.45 m/s
- THEN the option says to leave at 08:50

### Requirement: The first walk uses the user's pace

The first walking leg of each option SHALL be shown with the user's own walk time, based on the street distance TfL gives for that leg, in place of TfL's duration, in whole minutes rounded up. The entry overhead of the station or stop it leads to SHALL be included.

#### Scenario: Brisk walker
- GIVEN a first leg of 700 metres to a bus stop and an active pace of 1.75 m/s
- WHEN options are shown
- THEN the first walk is shown as 7 minutes

### Requirement: Walks and waits can be judged

Every walk of a way SHALL be shown with its minutes. For the selected way, each ride SHALL say about how often it comes around that time, from TfL's timetable or its live departures, so that the user knows whether a missed one matters. When TfL does not tell, the app SHALL say nothing about it. Each bus of the selected way SHALL say which stop it leaves from, with the letter on its sign when it has one. The page of a followed journey or trip SHALL name the stop to walk to and leave from in the same way.

#### Scenario: The right stop at a junction
- GIVEN a way by the 106 from Clissold Road, stop D
- WHEN the way is selected
- THEN the 106 is shown as leaving from Clissold Road, stop D

#### Scenario: A change of buses
- GIVEN a way by the 106 and then the 310, with a walk of 3 minutes between them
- WHEN the way is selected and TfL's timetable has six of the 310 in the hour around its time
- THEN the walk is shown as 3 minutes, and the 310 as coming about every 10 minutes

### Requirement: The next departures can be chosen from

For each option of a journey that leaves now, the app SHALL check live departures for the first transit leg and show the next ones that the user can catch with their walk time and buffer, both before and after the one TfL chose, up to 5. Each SHALL be shown with the clock time it comes, in words that need no knowledge of TfL's plan, and for the selected option also with about when the journey would then arrive. When at least three of the line are listed, the app SHALL say about how often they come. The user SHALL be able to follow the selected option with any of them in one tap, as with the departure that TfL chose, so that there is time for something else first. For a journey with a chosen time the app MUST NOT show live departures or claim that there are none.

Before the one TfL chose, a departure on another line or route of the same mode SHALL count when it calls where the leg ends. A bus on another route counts only if it calls at the stop where TfL's leg ends.

#### Scenario: TfL is too cautious
- GIVEN TfL suggests a bus 12 minutes away, and one on the same route is 7 minutes away
- WHEN the user's walk time and buffer come to 6 minutes
- THEN the earlier bus is among the next ones

#### Scenario: Time for a coffee
- GIVEN the 73 comes in 12, 20 and 29 minutes, and a walk time and buffer of 6 minutes
- WHEN the user follows the journey with the one in 29 minutes
- THEN the app says that they come about every 9 minutes
- AND the time to leave is in 23 minutes, with the alarm before it

#### Scenario: Another line goes there too
- GIVEN TfL suggests a Hammersmith & City line train from King's Cross to Liverpool Street
- WHEN the user can catch an earlier Metropolitan line train that calls at Liverpool Street
- THEN the earlier train is among the next ones

#### Scenario: Planned for later
- GIVEN a journey planned to arrive by 09:00 tomorrow, and a bus on the first leg's route 7 minutes away now
- WHEN its options are shown
- THEN that bus is not shown
- AND the app does not say that there is none
