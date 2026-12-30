# App Updates

## Purpose

The user should get a newer version without looking for it. Installing one ends the app, so it never happens while the app is following a journey or a trip.

## Requirements

### Requirement: A newer version is offered when nothing is active

When the user opens the Android app, no journey is followed, no trip is on and Google Play has a newer version for this copy, the app SHALL offer to download it while the app stays in use. It SHALL offer this at most once until its process ends. Once the version is downloaded, the app SHALL show a button that restarts it on that version, and SHALL install it only when the user presses that button. While a journey is followed or a trip is on, the app MUST NOT offer, show that button or install. When Play has no newer version or gives no answer, the app SHALL offer nothing.

#### Scenario: Installing when asked
- GIVEN no journey is followed, no trip is on and Google Play has a newer version
- WHEN the user opens the app and accepts the download
- THEN the app stays in use while it downloads, and then shows a button to restart

#### Scenario: Following a journey
- GIVEN a newer version is downloaded
- WHEN the user follows a journey
- THEN the button to restart is gone until the journey has ended
