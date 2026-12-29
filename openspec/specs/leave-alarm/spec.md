# Leave Alarm

## Purpose

The user wants to stop watching the clock and be told when to walk out of the door. For the live departure of a followed journey, the app adapts as it runs late or early, keeps counting down when the network fails, and asks for the permissions an alarm needs before appearing to set one. `journey-following` owns the alarm itself, its sound, its notification and its alerts, and refers here for live departure tracking and permissions.

## Requirements

### Requirement: Time to leave moves with the live departure

While a followed journey tracks a live departure, the time to leave SHALL be the departure's predicted arrival minus the walk time and the safety buffer, and SHALL move whenever the prediction moves.

#### Scenario: The bus is delayed
- GIVEN a followed journey tracking a live bus, due to leave in 6 minutes
- WHEN TfL's prediction for that bus moves 3 minutes later
- THEN the time to leave moves to 9 minutes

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
- WHEN the followed journey tracks the later one and the predictions refresh
- THEN it still follows the later train

#### Scenario: No vehicle identity
- GIVEN a followed journey tracking a DLR train reported without a vehicle identity
- WHEN the predictions refresh
- THEN it still follows that train

### Requirement: When a departure counts as dropped

When the followed departure is missing from two refreshes in a row and was last more than 60 seconds away, it SHALL count as dropped. A failed refresh SHALL NOT count as missing.

#### Scenario: Ghost bus
- GIVEN a followed bus last seen 6 minutes away
- WHEN two successful refreshes in a row do not include it
- THEN the bus counts as dropped

#### Scenario: Tunnel
- GIVEN a followed bus last seen 6 minutes away
- WHEN two refreshes in a row fail because there is no network
- THEN the bus does not count as dropped

### Requirement: Countdown continues without a network

When a refresh fails the app SHALL keep counting down from the last predicted arrival and SHALL show how old that prediction is until a refresh succeeds.

#### Scenario: Losing signal
- GIVEN a followed journey whose last prediction is 45 seconds old
- WHEN a refresh fails
- THEN the countdown continues
- AND the app says the data is less than 1 minute old

### Requirement: Missing permissions are explained before they matter

If the app lacks permission to notify or to set exact alarms, it SHALL say so when the user starts to follow a journey and take them to the setting. It MUST NOT appear to have set an alarm that cannot sound.

#### Scenario: Exact alarms not allowed
- GIVEN the exact alarm permission is not granted
- WHEN the user starts to follow a journey
- THEN the app explains what is missing and opens the setting
- AND no alarm is shown as active until it is granted

### Requirement: Earlier departure alarms survive the update

An alarm for a single departure that an earlier version set SHALL go on after the update as a followed journey, and SHALL sound at its time to leave.

#### Scenario: Active departure alarm across an update
- GIVEN an earlier version stored an alarm for a single departure
- WHEN the updated app reads its stored alarm
- THEN it continues as a followed journey and sounds at that departure's time to leave
