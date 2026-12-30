# Journey Following

## Purpose

The user has chosen a way to get somewhere and wants to forget about it until it is time to go. The app keeps the goal, not only the departure: it checks the way again as the time to leave nears, says what to do instead when something goes wrong, early enough to act on it, and sounds an alarm with time to get out of the door.

## Requirements

### Requirement: Be told when to leave

The user SHALL be able to follow the selected way of a journey with one tap, whether it leaves now, leaves at a chosen time or arrives by one. The app SHALL then show the time to leave, the time of the alarm, the way and the arrival, also in a persistent notification from which the user can cancel. One followed journey or trip SHALL be active at a time. Following a journey SHALL ask before it replaces another. Of the rules in `leave-alarm`, only those that this capability names apply to a followed journey.

#### Scenario: Hours ahead
- GIVEN it is 16:15 and the selected way leaves at 18:24 to arrive by 19:00
- WHEN the user asks to be told when to leave
- THEN the app shows that journey as followed, with 18:24 as its time to leave

#### Scenario: Cancelling
- GIVEN a followed journey
- WHEN the user cancels it from the notification
- THEN checking stops and no alarm sounds

### Requirement: The way is checked until it is time to leave

The app SHALL check the followed way again with TfL, and the status of its lines, from 2 hours before the time to leave at the latest: at least every 10 minutes, and at least every 5 minutes in the last hour. Once TfL lists live departures for the first ride, the time to leave SHALL come from the live departure that fits the way. The app SHALL match that departure from one refresh to the next, and refresh it as often, as `leave-alarm` says. When it is dropped, as `leave-alarm` defines that, the app SHALL check the way again and tell the user only of the changes named under "Changes are told in time to recover". A failed check SHALL keep the last known plan and show how old it is.

#### Scenario: The live bus appears
- GIVEN a followed way whose first ride is a bus planned for 18:11, and a walk time and buffer of 7 minutes
- WHEN TfL lists that bus live for 18:14
- THEN the time to leave becomes 18:07

#### Scenario: No network
- GIVEN a followed journey last checked 12 minutes ago
- WHEN the next check fails
- THEN the time to leave stays as it was
- AND the app says that it was last checked 12 minutes ago

### Requirement: The user's choice is kept while it works

The app SHALL stay with the lines the user chose for as long as TfL still plans that way and it can arrive by the arrival time, even when another way has become better. When the user chose one journey of a way, the app SHALL also stay with that one for as long as it works, even when another by the same lines is better. A journey that arrives after the arrival time SHALL be kept when the user follows it, with how late it is, until it would arrive more than 10 minutes later than it was planned to. When the chosen way no longer works, because a line on it is suspended or closed, TfL no longer plans it, or it would arrive late, the app SHALL move to the way that `journey-planning` would select first. When a check finds no way at all, the app SHALL go on checking.

#### Scenario: Another way becomes faster
- GIVEN the user follows a way by bus that arrives in time
- WHEN a way by Tube now lets the user leave later
- THEN the app stays with the bus and does not alert

#### Scenario: The time that the user chose
- GIVEN an arrival time of 19:00, and the user follows the 73 with 18:04 as the time to leave, though one at 18:24 is also in time
- WHEN the way is checked
- THEN the time to leave stays 18:04

#### Scenario: Late from the start
- GIVEN an arrival time of 19:00, and the user follows a bus that arrives at 19:06
- WHEN a check finds that it now arrives at 19:09
- THEN the app stays with it, says that it is 9 minutes late, and does not alert

#### Scenario: The line is suspended
- GIVEN the user follows a way by the Victoria line, and a way by the 73 bus also arrives in time
- WHEN TfL reports the Victoria line suspended
- THEN the app follows the way by the 73 bus

### Requirement: Changes are told in time to recover

The app SHALL alert the user, with sound and vibration as the phone's settings allow, as soon as a check finds that they must take other lines, must leave at least 3 minutes earlier, will now arrive late, or have no way left to get there. The alert SHALL say what happened, what to take, the new time to leave and whether they will still arrive in time, and the other ways SHALL be one tap away. With no way left, the alert SHALL say that instead, and so SHALL the alarm if it is still so by then. A change that asks for none of these SHALL update the times without an alert.

#### Scenario: Tube to bus
- GIVEN it is 17:32 and the user follows the Victoria line with 18:24 as the time to leave, to arrive by 19:00
- WHEN a check finds the line suspended and the best other way is the 73, leaving at 18:04 and arriving at 18:55
- THEN the user is alerted at once to take the 73, leaving at 18:04 and not at 18:24, and that they will still arrive in time

#### Scenario: A little more time
- GIVEN a followed journey with 18:24 as the time to leave
- WHEN a check moves it to 18:28 by the same lines
- THEN the time to leave shows 18:28 and there is no alert

#### Scenario: Too late to arrive in time
- GIVEN a followed journey to arrive by 19:00
- WHEN no way arrives by 19:00 any more and the fastest arrives at 19:08 by leaving now
- THEN the user is alerted to leave now, by that way, and that they will be 8 minutes late

#### Scenario: No way left
- GIVEN the user follows a way by the Victoria line
- WHEN a check finds the line suspended and no other way to get there
- THEN the user is alerted at once that there is no way left

### Requirement: The alarm leaves time to get out

For a followed journey the alarm SHALL sound and vibrate the time to get out before the time to leave, at the alarm volume, even when the phone is silenced, locked or idle, and SHALL then count down to the time to leave. It SHALL sound once for each journey followed. When a change takes the time left from at least the time to get out to less than that, it SHALL sound at once. When the user starts to follow with less than that left, it SHALL sound at the time to leave instead. Stopping the sound SHALL NOT end the journey: the countdown, the checks and the alerts SHALL go on until the time to leave.

#### Scenario: Three minutes at home
- GIVEN a followed journey with 18:24 as the time to leave and 3 minutes to get out
- WHEN it is 18:21
- THEN the alarm sounds and the app says to leave in 3 minutes

#### Scenario: Already nearly time
- GIVEN a way whose time to leave is 2 minutes away and 3 minutes to get out
- WHEN the user asks to be told when to leave
- THEN the alarm sounds in 2 minutes

### Requirement: An unanswered alarm goes silent

When the user has not stopped the alarm of a followed journey within 5 minutes of its start, the app SHALL stop the sound. That SHALL NOT end the journey. On an iPhone, the app can do so only while it runs.

#### Scenario: Nobody stops it
- GIVEN a followed journey with 10 minutes to get out, whose alarm has started to sound
- WHEN 5 minutes pass and nobody stops it
- THEN the sound stops and the journey is still followed

### Requirement: A followed journey ends by itself

A followed journey that the user has neither ended nor gone on with as a trip SHALL end 5 minutes after its time to leave, or as soon as the app next runs after that. Unless the user had stopped its alarm, a notification SHALL then say that they missed the time to leave, and for where.

#### Scenario: Missed
- GIVEN a followed journey to Work whose alarm nobody has stopped
- WHEN 5 minutes have passed since its time to leave
- THEN the journey ends, and a notification says that the user missed the time to leave for Work

#### Scenario: Alarm stopped
- GIVEN a followed journey whose alarm the user has stopped
- WHEN 5 minutes have passed since its time to leave
- THEN the journey ends without that notification

### Requirement: The time to get out can be changed

The time to get out SHALL be 3 minutes until the user changes it. The user SHALL be able to change it where the way is chosen, from 0 to 60 minutes, and see the time of the alarm change with it. Beside that time the app SHALL say how long before the time to leave the alarm sounds, or that it sounds at the time to leave when it does. The user SHALL be able to do the same while the journey is followed, until the alarm sounds, and that counts for this journey alone. A change made where the way is chosen SHALL be remembered for the saved place where the journey starts, or for everywhere else when it starts at none. Whether the current location is at a saved place, within 150 metres of it, SHALL be worked out on the phone.

#### Scenario: Wherever the journey starts
- GIVEN the user has not changed the time to get out and is several kilometres from every saved place
- WHEN the user plans a journey from the current location that leaves at 08:02
- THEN the app says that the alarm is at 07:59, 3 minutes before leaving

#### Scenario: Changed while waiting
- GIVEN a followed journey that leaves at 18:24, with its alarm at 18:21
- WHEN the user changes the time to get out to 1 minute at 18:00
- THEN the alarm is at 18:23, and the app says that this is 1 minute before leaving

#### Scenario: Current location is a saved place
- GIVEN the user changed the time to get out to 10 minutes away from every saved place, and not at Home
- WHEN the user plans a journey from the current location, 40 metres from Home
- THEN the time to get out is 3 minutes

#### Scenario: Remembered for a place
- GIVEN the user changed the time to get out to 5 minutes for a journey from Work
- WHEN the user next plans a journey from Work
- THEN it is 5 minutes

### Requirement: Following survives failure

While a journey is followed the app SHALL keep a system alarm set for the latest known time of the alarm, so that it sounds even if checking has stopped, the app's process has been killed or the phone has restarted. If a permission needed for the alarm or the alerts is missing, the app SHALL say so when the user starts to follow, as `leave-alarm` says, and MUST NOT appear to follow a journey whose alarm cannot sound.

#### Scenario: Process killed
- GIVEN a followed journey whose alarm is due in 40 minutes
- WHEN the system kills the app's process
- THEN the alarm still sounds in 40 minutes or, if the app has checked again since, at the newer time

#### Scenario: Phone restarted
- GIVEN a followed journey whose alarm is due in 40 minutes
- WHEN the phone restarts and takes 2 minutes
- THEN the journey is still followed and the alarm sounds in 38 minutes

### Requirement: The start is where the user was

A journey followed from the current location SHALL be checked from the position it was planned from, because the app does not read the location in the background. When the user opens the app and is more than 200 metres from that position before the alarm has sounded, the app SHALL check the journey again from where they are now.

#### Scenario: Moved since
- GIVEN a journey followed from the current location, with an alarm due in an hour
- WHEN the user opens the app 2 kilometres from there
- THEN the time to leave is worked out from the new position

### Requirement: On an iPhone, checks depend on the iPhone

An iPhone suspends the app soon after the user leaves it. There, the app SHALL check a followed journey as this capability and `leave-alarm` say while it is open, and as the user opens it. Otherwise it SHALL ask the iPhone to run each check when it is due, and check whenever the iPhone does, which can be later or not at all. The alarm SHALL be kept by the iPhone itself, for the latest known time, and SHALL sound whether the app runs or not. In place of a persistent notification, the app itself SHALL show the followed journey and let the user cancel it.

#### Scenario: App not open
- GIVEN a followed journey on an iPhone whose alarm is due in 40 minutes, and an app that is not open
- WHEN the iPhone does not let the app check in that time
- THEN the alarm sounds in 40 minutes, also on silent

#### Scenario: Alarm no longer allowed
- GIVEN a followed journey on an iPhone that has accepted its alarm
- WHEN the user no longer allows the app to set alarms
- THEN the app says that alarms are not allowed, as soon as it runs, and does not take the alarm for stopped by the user

#### Scenario: Opened after the time to leave
- GIVEN a followed journey on an iPhone whose alarm the user has not stopped
- WHEN the app first runs again 10 minutes after the time to leave
- THEN a notification says that the user missed the time to leave, and that alarms are not allowed if that is so

#### Scenario: Opened again
- GIVEN a followed journey on an iPhone, last checked 30 minutes ago
- WHEN the user opens the app
- THEN the app checks the journey at once
