# On-device Data

## Purpose

This is a personal app for one person commuting in London. It has no accounts, no server of its own and no adverts, so where the user lives, works and walks is stored only on their phone. The one service that learns a position or an address is TfL, and only when the app asks it for a search, a walk or a journey.

## Requirements

### Requirement: Everything is stored on the device

Saved stops, saved places, walk times, settings, alarms and followed journeys SHALL be stored only on the device and SHALL survive restarts and app updates. The app MUST NOT include analytics, advertising or an account.

#### Scenario: Restart
- GIVEN saved stops and a changed pace
- WHEN the phone restarts
- THEN both are unchanged

### Requirement: TfL is the only service contacted

The app SHALL send journey, address and stop requests only to TfL's API, over HTTPS.

#### Scenario: A day's use
- GIVEN the app is used to search, view departures and run an alarm
- WHEN its own network requests are inspected
- THEN every one goes to TfL's API

### Requirement: An address is sent only for a search or a journey

The app SHALL send an address, or the position of a saved place, only when the user searches for it, opens it from another app with Leave Now, plans a journey that starts or ends there, or follows such a journey. For a followed journey it SHALL stop at the time to leave or when the user cancels. While the user types in a search, the app MAY send the text to TfL to suggest places, once it has at least 3 letters and the user pauses. It SHALL look for places that the user saved or used recently on the device alone. The name the user gave a saved place MUST NOT be sent. Addresses, saved places, searches and text received from other apps MUST NOT appear in logs.

#### Scenario: Typing without a pause
- GIVEN the user is choosing the end of a journey
- WHEN they type part of an address and go back at once
- THEN no request contains what they typed

#### Scenario: Looking at saved places
- GIVEN Home and Work are set
- WHEN the user opens the app and looks at the saved places without planning a journey
- THEN no request contains the address or position of either

#### Scenario: Following ends
- GIVEN a followed journey to Home
- WHEN the user cancels it
- THEN no later request contains the position of Home until the user plans another journey there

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

The database that holds saved stops SHALL be encrypted, with a key protected by Android Keystore. The one exception is a plain database from an earlier version that the phone cannot convert: it SHALL be kept and stay in use, and converting it tried again at the next start. An encrypted database that cannot be unlocked MUST NOT be deleted or replaced. Alarm, followed-journey and walk-recording data SHALL be kept in the same private storage, excluded from backup. Followed-journey data can hold the position of a saved place, so it SHALL also be encrypted, with a key protected by Android Keystore.

#### Scenario: Stops saved by an earlier version
- GIVEN an earlier version saved stops in a plain database and the phone can encrypt it
- WHEN the updated app first reads the saved stops
- THEN every stop is unchanged and the plain database is gone

#### Scenario: Database cannot be unlocked
- GIVEN an encrypted database that the phone temporarily cannot unlock
- WHEN the user opens the app
- THEN the app says so and deletes nothing, and the saved stops are back once the phone can unlock it

### Requirement: Saved places are stored encrypted

Saved places SHALL be stored encrypted in the same database as saved stops and excluded from backup. The exception for a plain database does not cover them: while the phone cannot encrypt that database, the app MUST NOT save a place and SHALL say why. Adding them to the app MUST NOT change or lose any saved stop.

#### Scenario: Updating from a version without saved places
- GIVEN stops saved by a version of the app that had no saved places
- WHEN the app is updated and a place is saved
- THEN every saved stop is unchanged

#### Scenario: Database is still plain
- GIVEN a plain database of saved stops that the phone cannot convert
- WHEN the user tries to save a place
- THEN the app says that it cannot be stored safely and does not save it
- AND the saved stops still work

#### Scenario: Places cannot be unlocked
- GIVEN saved places that the phone temporarily cannot unlock
- WHEN the user chooses the end of a journey
- THEN the app says that saved places cannot be read, rather than offering to set Home and Work again
- AND they are back once the phone can unlock them

### Requirement: Recent places are stored encrypted

The places that the user searched for and chose SHALL be stored only on the device, encrypted with a key protected by Android Keystore, and excluded from backup. The app SHALL keep at most the 8 latest, let the user remove one, and MUST NOT log them.

#### Scenario: Removing a recent place
- GIVEN a recent place
- WHEN the user removes it
- THEN it is no longer listed, also after the app restarts

### Requirement: Location only on demand

The app SHALL read the phone's location only while the user is using the app, when it needs a distance or a walk to a stop, shows the user's position on a map, plans a journey that the user starts or ends at the current location, or checks whether the user has moved since following one from there, or follows a trip that the user has started. During such a trip it MAY read the location while the phone's screen is off or another app is open, from when the user starts it until it ends, and SHALL show a notification for as long as it does. It MUST NOT request background location. If location is refused, saved stops with an exact walk time SHALL work fully.

#### Scenario: Location refused
- GIVEN location permission is refused and a saved stop has an exact walk time
- WHEN the user starts an alarm there
- THEN the alarm works

### Requirement: The position is sent only for a walk or a journey

The app SHALL send the user's position only to TfL, and only to get the walk to a stop that is open or has an active alarm, or to plan or follow a journey that starts or ends at the current location. Showing the screen that opens the app, or the saved stops and their map, MUST NOT send it. Following a trip on the way MUST NOT send it either: where the user is on the trip SHALL be worked out on the phone. The app's own explanation of location SHALL say when TfL gets the position.

#### Scenario: Opening the app
- GIVEN location is allowed, and stops and places are saved
- WHEN the user opens the app, opens the saved stops and looks around the map without opening a stop
- THEN no request contains the user's position

#### Scenario: Reading the explanation
- GIVEN location is allowed
- WHEN the user reads about location in settings
- THEN it says that TfL gets the position for the walk to a stop and for a journey from or to where the user is, and again while such a journey is followed

### Requirement: Safety buffer setting

The user SHALL be able to set the safety buffer added to every walk time. It SHALL default to 60 seconds.

#### Scenario: Larger buffer
- GIVEN the buffer is changed to 120 seconds
- WHEN departures are next shown
- THEN catchable departures are judged with 120 seconds
