# On-device Data

## Purpose

This is a personal app for one person commuting in London. It has no accounts, no server of its own and no adverts, so where the user lives, works and walks is stored only on their phone. The one service that learns a position is TfL, and only when the app asks it for a walk or a journey.

## Requirements

### Requirement: Everything is stored on the device

Saved stops, walk times, settings and alarms SHALL be stored only on the device and SHALL survive restarts and app updates. The app MUST NOT include analytics, advertising or an account.

#### Scenario: Restart
- GIVEN saved stops and a changed pace
- WHEN the phone restarts
- THEN both are unchanged

### Requirement: TfL is the only service contacted

The app SHALL send journey and stop requests only to TfL's API, over HTTPS.

#### Scenario: A day's use
- GIVEN the app is used to search, view departures and run an alarm
- WHEN its own network requests are inspected
- THEN every one goes to TfL's API

### Requirement: The TfL key is the user's setting

The user SHALL be able to enter their TfL API key in settings. The key MUST NOT appear in the repository, in the built app or in logs. Without a key the app SHALL still work within TfL's anonymous limits. The key SHALL be stored encrypted, with a key held by Android Keystore. The one exception is a plain-text key from an earlier version that the phone cannot encrypt: it SHALL be kept as it was, and encrypting it tried again at the next start.

#### Scenario: No key entered
- GIVEN no key has been entered
- WHEN the user opens a saved stop
- THEN departures are requested without a key

#### Scenario: Key stored by an earlier version
- GIVEN an earlier version stored the key as plain text and the phone can encrypt it
- WHEN the updated app first reads its settings
- THEN the key still works and is no longer stored as plain text

#### Scenario: Key cannot be read when another setting is saved
- GIVEN a stored key that the phone temporarily cannot decrypt
- WHEN the user saves another setting without touching the key
- THEN the stored key is kept and works again once the phone can decrypt it

### Requirement: Saved stops are stored encrypted

The database that holds saved stops SHALL be encrypted, with a key protected by Android Keystore. The one exception is a plain database from an earlier version that the phone cannot convert: it SHALL be kept and stay in use, and converting it tried again at the next start. An encrypted database that cannot be unlocked MUST NOT be deleted or replaced. Alarm and walk-recording data SHALL be kept in the same private storage, excluded from backup.

#### Scenario: Stops saved by an earlier version
- GIVEN an earlier version saved stops in a plain database and the phone can encrypt it
- WHEN the updated app first reads the saved stops
- THEN every stop is unchanged and the plain database is gone

#### Scenario: Database cannot be unlocked
- GIVEN an encrypted database that the phone temporarily cannot unlock
- WHEN the user opens the app
- THEN the app says so and deletes nothing, and the saved stops are back once the phone can unlock it

### Requirement: Location only on demand

The app SHALL read the phone's location only while the user is using the app, when it needs a distance or a walk to a stop, shows the user's position on a map, or plans a journey that the user starts or ends at the current location, and MUST NOT request background location. If location is refused, saved stops with an exact walk time SHALL work fully.

#### Scenario: Location refused
- GIVEN location permission is refused and a saved stop has an exact walk time
- WHEN the user starts an alarm there
- THEN the alarm works

### Requirement: The position is sent only for a walk or a journey

The app SHALL send the user's position only to TfL, and only to get the walk to a stop that is open or has an active alarm, or to plan a journey that starts or ends at the current location. Showing the home screen or its map MUST NOT send it. The app's own explanation of location SHALL say when TfL gets the position.

#### Scenario: Home screen
- GIVEN location is allowed and stops are saved
- WHEN the user opens the app and looks around the map without opening a stop
- THEN no request contains the user's position

#### Scenario: Reading the explanation
- GIVEN location is allowed
- WHEN the user reads about location in settings
- THEN it says that TfL gets the position for the walk to a stop and for a journey from or to where the user is

### Requirement: Safety buffer setting

The user SHALL be able to set the safety buffer added to every walk time. It SHALL default to 60 seconds.

#### Scenario: Larger buffer
- GIVEN the buffer is changed to 120 seconds
- WHEN departures are next shown
- THEN catchable departures are judged with 120 seconds
