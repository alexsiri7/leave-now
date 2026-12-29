# Look and Feel

## Purpose

The user glances at the app on the way out of the door. The minutes until they must leave come first, in a form they can read at arm's length, and words are used only where a number, colour or shape does not say it.

## Requirements

### Requirement: Time to leave comes first

Wherever a catchable departure is shown with a known walk time, the app SHALL show the minutes until the user must leave more prominently than the minutes until it arrives. A journey planned for a chosen time is the exception: it shows the clock time to leave instead, as `journey-planning` says, and once it is followed, what "The alarm fills the screen" says.

### Requirement: Lines are recognised by colour and name

Lines SHALL be shown as badges in TfL's colour for that line or mode, darkened or lightened only as far as its text needs to be readable. Colour MUST NOT be the only sign of a line, of a departure being catchable or of a disruption.

#### Scenario: Seen without colour
- GIVEN the phone's display is set to greyscale
- WHEN the user views the ways of a journey
- THEN each line, and which departures are catchable, can still be told

### Requirement: The alarm fills the screen

While a journey is followed, opening the app SHALL show a full-screen countdown to the time to leave, with its destination and arrival; while its time to leave is more than an hour away, it shows the clock time instead of a countdown. From the time to leave, it SHALL say to leave now and look clearly different from the countdown. The user SHALL be able to go to the rest of the app and back without ending the followed journey. It SHALL also show when its alarm sounds, or did, and every step of the trip: each walk and ride with the clock time it starts, how long it takes, the line, and where to get on and off.

#### Scenario: Time to leave
- GIVEN a followed journey shown on the screen
- WHEN the time to leave is reached
- THEN the screen changes to say to leave now, with one button that stops the alarm

#### Scenario: Knowing the trip
- GIVEN a followed journey that leaves at 08:30 by the Weaver line and then the Victoria line, with its alarm at 08:27
- WHEN the user opens the app at 08:20
- THEN the screen shows 08:27 as the time of the alarm
- AND the walk to the station, when each train leaves, where to change and the arrival

#### Scenario: A journey later today
- GIVEN a followed journey whose time to leave is 18:24
- WHEN the user opens the app at 16:15
- THEN the screen says to leave at 18:24, and for where

### Requirement: A changed plan is unmistakable

When the user opens the app from an alert that a followed journey has changed, or before they have seen that change, the app SHALL fill the screen with what to take now and the new time to leave, with the old time beside it. It SHALL look clearly different from the countdown and from the time to leave, and stay until the user confirms it or chooses another way. From the time to leave, the screen that says to leave now SHALL take its place, naming what to take now, so that the alarm can always be stopped.

#### Scenario: Tube to bus
- GIVEN a followed journey that moved from the Victoria line at 18:24 to the 73 at 18:04
- WHEN the user opens the app
- THEN the screen says to take the 73 and to leave at 18:04, not at 18:24
- AND it says whether the user will still arrive in time

### Requirement: Light, dark and large text

Every screen SHALL follow the phone's light or dark theme, map included, and SHALL stay usable at the largest system font size.

#### Scenario: Dark theme
- GIVEN the phone uses its dark theme
- WHEN the user views the ways of a journey
- THEN the map and the panels over it are dark
