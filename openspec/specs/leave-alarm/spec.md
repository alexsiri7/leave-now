# Leave Alarm

## Purpose

The user wants to stop watching the clock and be told when to walk out of the door. The app follows one chosen departure, adapts as it runs late or early, and sounds an alarm at the moment to leave. A missed alarm means a missed bus, so it must still sound when the network or the app itself fails. This is the alarm on one departure. A followed journey has its own alarm and alerts, as `journey-following` says, and takes from here only what is named there.

## Requirements

### Requirement: Alarm on a chosen departure

The user SHALL be able to start an alarm on any listed departure. The time to leave SHALL be the departure's predicted arrival minus the walk time and the safety buffer, and SHALL move whenever the prediction moves. One alarm SHALL be active at a time, and starting one on another departure SHALL replace it. Starting one while a journey is followed SHALL ask first.

#### Scenario: The bus is delayed
- GIVEN an alarm due in 6 minutes
- WHEN TfL's prediction for that bus moves 3 minutes later
- THEN the alarm is due in 9 minutes

### Requirement: The alarm sounds at the time to leave

When the time to leave is reached the app SHALL sound and vibrate as an alarm, at the alarm volume, even when the phone is silenced, locked or idle. It SHALL sound once for each alarm started.

#### Scenario: Phone on silent
- GIVEN an active alarm and a phone with its ringer muted
- WHEN the time to leave is reached
- THEN the alarm is heard at the alarm volume

### Requirement: The alarm survives failure of live tracking

While an alarm is active the app SHALL keep a system alarm set for the latest known time to leave, updated with every new prediction, so the alarm sounds even if live tracking has stopped or the app's process has been killed.

#### Scenario: Process killed
- GIVEN an active alarm due in 5 minutes
- WHEN the system kills the app's process
- THEN the alarm still sounds in 5 minutes

### Requirement: Countdown while tracking

While an alarm is active a persistent notification SHALL show the minutes until the time to leave, the line, the destination and the minutes until arrival, and SHALL let the user cancel.

#### Scenario: Reading the countdown
- GIVEN an alarm on the 73 to Victoria, arriving in 11 minutes, with 5 minutes of walk time and buffer
- WHEN the user looks at the notification
- THEN it says to leave in 6 minutes and that the 73 to Victoria arrives in 11 minutes

#### Scenario: Cancelling
- GIVEN an active alarm
- WHEN the user cancels it from the notification
- THEN tracking stops and no alarm sounds

### Requirement: Polling tightens as the time to leave nears

The app SHALL refresh the prediction every 120 seconds while the time to leave is more than 15 minutes away, every 60 seconds from 15 down to 5 minutes, and every 30 seconds under 5 minutes.

#### Scenario: Entering the last five minutes
- GIVEN the time to leave is 4 minutes away
- WHEN a refresh completes
- THEN the next one happens 30 seconds later

### Requirement: Same departure followed on every mode

The app SHALL follow the chosen departure from one refresh to the next. For buses it SHALL use the vehicle's identity. For other modes, where TfL's vehicle identity can be shared or absent, it MUST NOT rely on that identity alone and SHALL also match line, direction or destination, platform where given, and closeness of predicted time.

#### Scenario: Two trains share an identity
- GIVEN two Northern line trains that TfL both reports as vehicle "000", 3 and 9 minutes away
- WHEN the user has an alarm on the later one and the predictions refresh
- THEN the alarm still follows the later train

#### Scenario: No vehicle identity
- GIVEN an alarm on a DLR train reported without a vehicle identity
- WHEN the predictions refresh
- THEN the alarm still follows that train

### Requirement: A dropped departure is reported

When the followed departure is missing from two refreshes in a row and was last more than 60 seconds away, the app SHALL alert the user at once, say when the next departure on that line is due, and offer to follow it in one tap. A failed refresh SHALL NOT count as missing.

#### Scenario: Ghost bus
- GIVEN an alarm on a bus last seen 6 minutes away
- WHEN two successful refreshes in a row do not include it and the next bus on that line is 14 minutes away
- THEN the user is told the bus has dropped and the next is in 14 minutes
- AND one tap moves the alarm to the next bus

#### Scenario: Tunnel
- GIVEN an alarm on a bus last seen 6 minutes away
- WHEN two refreshes in a row fail because there is no network
- THEN the bus is not reported as dropped

### Requirement: Countdown continues without a network

When a refresh fails the app SHALL keep counting down from the last predicted arrival and SHALL show how old that prediction is until a refresh succeeds.

#### Scenario: Losing signal
- GIVEN an active alarm whose last prediction is 45 seconds old
- WHEN a refresh fails
- THEN the countdown continues
- AND the notification says the data is less than 1 minute old

### Requirement: Missing permissions are explained before they matter

If the app lacks permission to notify or to set exact alarms, it SHALL say so when the user starts an alarm and take them to the setting. It MUST NOT appear to have set an alarm that cannot sound.

#### Scenario: Exact alarms not allowed
- GIVEN the exact alarm permission is not granted
- WHEN the user starts an alarm
- THEN the app explains what is missing and opens the setting
- AND no alarm is shown as active until it is granted
