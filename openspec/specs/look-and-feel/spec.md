# Look and Feel

## Purpose

The user glances at the app on the way out of the door. The minutes until they must leave come first, in a form they can read at arm's length, and words are used only where a number, colour or shape does not say it.

## Requirements

### Requirement: Time to leave comes first

Wherever a catchable departure is shown with a known walk time, the app SHALL show the minutes until the user must leave more prominently than the minutes until it arrives. The home screen SHALL show this for the next catchable departure of each saved stop whose walk time is known.

#### Scenario: Home screen
- GIVEN a saved stop with a walk time and buffer of 5 minutes and its next catchable bus 7 minutes away
- WHEN the user opens the app
- THEN that stop shows that the user must leave in 2 minutes

### Requirement: Departures against the walk

An open stop SHALL show its upcoming departures along a line of time, with the walk time and buffer marked on it, above the list of departures.

#### Scenario: One too soon
- GIVEN a walk time and buffer of 5 minutes, and buses 3 and 7 minutes away
- WHEN the user opens the stop
- THEN the first bus is inside the marked walk and the second is beyond it

### Requirement: Lines are recognised by colour and name

Lines SHALL be shown as badges in TfL's colour for that line or mode. Colour MUST NOT be the only sign of a line, of a departure being catchable or of a disruption.

#### Scenario: Seen without colour
- GIVEN the phone's display is set to greyscale
- WHEN the user views a stop
- THEN each line, and which departures are catchable, can still be told

### Requirement: The alarm fills the screen

While an alarm is active, opening the app SHALL show a full-screen countdown to the time to leave, the departure and the walk. From the time to leave, it SHALL say to leave now and look clearly different from the countdown. The user SHALL be able to go to the rest of the app and back without ending the alarm.

#### Scenario: Time to leave
- GIVEN an active alarm shown on the screen
- WHEN the time to leave is reached
- THEN the screen changes to say to leave now, with one button that stops the alarm

### Requirement: Light, dark and large text

Every screen SHALL follow the phone's light or dark theme, map included, and SHALL stay usable at the largest system font size.

#### Scenario: Dark theme
- GIVEN the phone uses its dark theme
- WHEN the user opens the app
- THEN the map and the panels over it are dark
