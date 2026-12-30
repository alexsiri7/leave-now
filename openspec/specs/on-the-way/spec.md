# On the Way

## Purpose

Once the user has left, they want to know where they are in the trip without working it out: which step they are on, where their bus is, and when to get up. The app follows the trip from the door to the destination, and touches them on the wrist or in the pocket at the two moments that matter, getting off and boarding the next ride.

## Requirements

### Requirement: Start a trip at once

Where the ways to get to a place are shown, the user SHALL be able to start the selected one at once, beside being told when to leave. A trip started so has no alarm. From the time to leave, a journey that the user follows SHALL offer to go on as a trip, once its alarm is silent. One trip or followed journey SHALL be active at a time, and starting a trip SHALL ask before it replaces another.

#### Scenario: Leaving right now
- GIVEN the ways to get Home, with the 73 bus selected
- WHEN the user starts the trip
- THEN the trip page is shown with the walk to the stop as the current step
- AND no alarm is set

#### Scenario: From being told to leave
- GIVEN a followed journey whose time to leave has come and whose alarm the user has stopped
- WHEN the user starts the trip
- THEN the trip page shows the same way, with its first step as the current one

### Requirement: A trip needs notifications

If notifications are not allowed when the user starts a trip, the app MUST NOT start it, and SHALL say what is missing and offer to allow it. A trip has no alarm, so it SHALL start without permission to set exact alarms.

#### Scenario: Notifications not allowed
- GIVEN notifications are not allowed
- WHEN the user starts a trip
- THEN the app says so and starts no trip

#### Scenario: Only exact alarms not allowed
- GIVEN notifications are allowed and exact alarms are not
- WHEN the user starts a trip
- THEN the trip starts

### Requirement: The trip shows where the user is

Until the user arrives or ends the trip, the app SHALL show every step with the current one standing out, the expected arrival, and a map with the trip and the user's position. The current step SHALL follow the user's position on the way, and the expected times while there is no position, as in a tunnel. The user SHALL be able to move to the next step or back by hand. A notification SHALL show the current step and let the user end the trip. The trip SHALL end by itself when the user arrives.

#### Scenario: On the bus
- GIVEN a trip by the 73 bus and then a walk
- WHEN the user's position moves along the bus's route after it has left their stop
- THEN the ride on the 73 is the current step

#### Scenario: Underground
- GIVEN a trip whose Victoria line train was due to leave 2 minutes ago, and no position
- WHEN the user looks at the trip
- THEN the ride on the Victoria line is the current step

#### Scenario: Arriving
- GIVEN a trip on its last walk
- WHEN the user's position is at the destination
- THEN the trip ends

### Requirement: A forgotten trip ends by itself

A trip in which the user has not been seen to arrive SHALL end by itself, and the app SHALL then stop reading the location for it. On the last step, without a recent position, that SHALL be 10 minutes after the expected arrival. In every case it SHALL be at the latest 1 hour after the arrival planned when the trip started, or as soon as the app next runs after that.

#### Scenario: No position at the end
- GIVEN a trip on its last walk, expected to arrive at 18:55, and no recent position
- WHEN it is 19:05
- THEN the trip ends

#### Scenario: Somewhere else
- GIVEN a trip planned to arrive at 18:55, and a user whose position is not at the destination
- WHEN it is 19:55
- THEN the trip ends and the app no longer reads the location for it

### Requirement: A trip goes on after an interruption

When Android has ended the app's process, the phone has restarted or the app has been updated during a trip, the Android app SHALL go on with the trip, unless it is over by then. After a restart of the phone it SHALL do so once the user has unlocked it. While Android does not let the app read the location, the trip SHALL go by the expected times. If Android does not let the trip run at all, a notification SHALL say that it is paused until the user opens the app.

#### Scenario: Phone restarted
- GIVEN a trip on an Android phone
- WHEN the phone restarts and the user unlocks it
- THEN the app goes on with the trip

#### Scenario: Without the location
- GIVEN a trip whose walk to the stop should have ended 3 minutes ago, and an app that may not read the location
- WHEN the app goes on with the trip after its process was ended
- THEN the ride is the current step

### Requirement: Look-ups for a trip leave room for others

While 30 or more requests have gone to TfL in the last minute, the app SHALL hold back its look-ups for the bus on its way, and for a trip's next ride and the routes of its lines. TfL allows 50 a minute without a key, so this leaves room for alarms, searches and planning, which SHALL NOT wait for it.

#### Scenario: Many requests
- GIVEN 30 requests have gone to TfL in the last minute
- WHEN the trip page is about to ask where the bus is
- THEN it asks only once fewer than 30 have gone in the last minute

### Requirement: The bus is shown on its way

While a followed journey or a trip waits for a bus that TfL lists live, and while the user rides one, the map SHALL show about where the bus is, worked out from when TfL expects it at its next stops. While waiting, the app SHALL also say how many stops away it is. It SHALL say that the place is an estimate, and show no bus when TfL does not list one.

#### Scenario: Waiting for the bus
- GIVEN a followed journey by a 73 bus that TfL expects next at a stop 4 stops before the user's
- WHEN the user looks at the trip page
- THEN the map shows the bus near that stop
- AND the app says that it is 4 stops away

#### Scenario: Not live yet
- GIVEN a followed journey whose bus leaves in 90 minutes and is not listed live
- WHEN the user looks at the trip page
- THEN the map shows the trip without a bus

### Requirement: A vibration to get off

During a trip the phone SHALL vibrate once when it is time to get ready to get off a ride: as it nears the stop before the user's, by the user's position, or about a minute before the expected arrival when there is no position. A notification SHALL name the stop. It MUST NOT sound an alarm.

#### Scenario: One stop before
- GIVEN a trip on the 73 bus that gets off at Oxford Circus
- WHEN the user's position reaches the stop before it
- THEN the phone vibrates once and says to get off next at Oxford Circus

#### Scenario: On the Tube
- GIVEN a trip on the Victoria line, expected at Oxford Circus at 08:44, and no position
- WHEN it is 08:43
- THEN the phone vibrates once and says to get off at Oxford Circus

### Requirement: A vibration when the next ride is coming

During a trip with a change, once the user is off the ride before, the phone SHALL vibrate once when the next ride is about 2 minutes away by its live departure, or by TfL's plan when it is not listed live, and a notification SHALL name it. This does not apply to the first ride. It MUST NOT sound an alarm.

#### Scenario: Changing to a bus
- GIVEN a trip that changes from the Victoria line to the 73 bus, and a user waiting at the stop of the 73
- WHEN TfL expects the bus there in 2 minutes
- THEN the phone vibrates once and says that the 73 is coming

### Requirement: On an iPhone, a trip runs by its location

An iPhone keeps the app running after the user leaves it only while a trip reads the location. There, a trip that the user has started with precise location allowed SHALL be followed until it ends, also with the screen off. Without precise location it SHALL be followed while the app is open, and brought up to date when the user opens the app, and the trip SHALL say so. In place of the notification with the current step, the iPhone's own sign that the app reads the location SHALL be on. The notifications to get off and for the next ride SHALL vibrate or sound as the phone's settings say, because an app cannot choose only to vibrate.

#### Scenario: Phone in the pocket
- GIVEN a trip on the 73 bus on an iPhone, with precise location allowed and the screen off
- WHEN the user's position reaches the stop before Oxford Circus, where they get off
- THEN a notification says to get off next at Oxford Circus
