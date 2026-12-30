# On-device Data

## Purpose

This is a personal app for one person commuting in London. It has no accounts, no server of its own and no adverts, so where the user lives, works and walks is stored only on their phone. The one service that learns a position or an address is TfL, and only when the app asks it for a search or a journey.

## Requirements

### Requirement: Everything is stored on the device

Saved places, walk settings, alarms and followed journeys SHALL be stored only on the device and SHALL survive restarts and app updates. Saved stops of an earlier version SHALL remain in the database, though the app no longer shows them. The app MUST NOT include analytics, advertising or an account.

#### Scenario: Restart
- GIVEN saved places and a changed pace
- WHEN the phone restarts
- THEN both are unchanged

### Requirement: TfL is the only service contacted

The app SHALL send journey, address and stop requests only to TfL's API, over HTTPS.

#### Scenario: A day's use
- GIVEN the app is used to search, plan a journey and follow it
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
- WHEN the user searches or plans a journey
- THEN requests go to TfL without a key

#### Scenario: Key stored by an earlier version
- GIVEN an earlier version stored the key as plain text and the phone can encrypt it
- WHEN the updated app first reads its settings
- THEN the key still works and is no longer stored as plain text

#### Scenario: Key cannot be read when another setting is saved
- GIVEN a stored key that the phone temporarily cannot decrypt
- WHEN the user saves another setting without touching the key
- THEN the stored key is kept and works again once the phone can decrypt it

### Requirement: Saved stops of an earlier version are kept encrypted

The database that holds saved places and any saved stops of an earlier version SHALL be encrypted, with a key protected by Android Keystore. The one exception is a plain database from an earlier version that the phone cannot convert: it SHALL be kept and stay in use, and converting it tried again at the next start. An encrypted database that cannot be unlocked MUST NOT be deleted or replaced. Alarm and followed-journey data SHALL be kept in the same private storage, excluded from backup. Followed-journey data can hold the position of a saved place, so it SHALL also be encrypted, with a key protected by Android Keystore.

#### Scenario: Stops saved by an earlier version
- GIVEN an earlier version saved stops in a plain database and the phone can encrypt it
- WHEN the updated app first opens the database
- THEN every stop is unchanged and the plain database is gone

#### Scenario: Database cannot be unlocked
- GIVEN an encrypted database that the phone temporarily cannot unlock
- WHEN the user opens the app
- THEN the app says so and deletes nothing, and what was stored is back once the phone can unlock it

### Requirement: Saved places are stored encrypted

Saved places SHALL be stored encrypted in the same database as any saved stops of an earlier version and excluded from backup. The exception for a plain database does not cover them: while the phone cannot encrypt that database, the app MUST NOT save a place and SHALL say why. Adding them to the app MUST NOT change or lose any saved stop.

#### Scenario: Updating from a version without saved places
- GIVEN stops saved by a version of the app that had no saved places
- WHEN the app is updated and a place is saved
- THEN every saved stop is unchanged

#### Scenario: Database is still plain
- GIVEN a plain database of saved stops that the phone cannot convert
- WHEN the user tries to save a place
- THEN the app says that it cannot be stored safely and does not save it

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

### Requirement: An iPhone encrypts what is stored

On an iPhone, the app SHALL keep places, followed journeys, trips, settings and the TfL key in files that iOS encrypts, and that can be read only once the phone has been unlocked after a restart. That takes the place of Android Keystore there. The files SHALL be excluded from backup.

### Requirement: What cannot be stored is not started

If the phone cannot store a journey that the user wants to follow, or a trip that they start, the app MUST NOT start it, SHALL leave any active one as it was, and SHALL say so.

#### Scenario: Storage fails
- GIVEN a phone that cannot store a followed journey just now
- WHEN the user asks to be told when to leave
- THEN the app says that it could not be stored, and shows no new journey as followed

### Requirement: Notifications show the journey on a locked phone

On an Android phone, the notifications of a followed journey and of a trip SHALL show their full content on the lock screen, as far as the phone's settings allow. That can include the destination, the way and the times.

### Requirement: Location only on demand

The app SHALL read the phone's location only while the user is using the app, when it shows the user's position on a map, plans a journey that the user starts or ends at the current location, or checks whether the user has moved since following one from there, or follows a trip that the user has started. During such a trip it MAY read the location while the phone's screen is off or another app is open, from when the user starts it until it ends, and SHALL show a notification for as long as it does, or on an iPhone, the iPhone's own sign of it. It MUST NOT request background location.

#### Scenario: Location refused
- GIVEN location permission is refused
- WHEN the user chooses a destination
- THEN the app asks where the journey starts and plans from there without location

### Requirement: The position is sent only for a journey

The app SHALL send the user's position only to TfL, and only to plan or follow a journey that starts or ends at the current location. Showing the screen that opens the app MUST NOT send it. Following a trip on the way MUST NOT send it either: where the user is on the trip SHALL be worked out on the phone. The app's own explanation of location SHALL say when TfL gets the position.

#### Scenario: Opening the app
- GIVEN location is allowed and places are saved
- WHEN the user opens the app and looks at the saved places without planning a journey
- THEN no request contains the user's position

#### Scenario: Reading the explanation
- GIVEN location is allowed
- WHEN the user reads about location in settings
- THEN it says that TfL gets the position for a journey from or to where the user is, and again while such a journey is followed

### Requirement: Safety buffer setting

The user SHALL be able to set the safety buffer added to every walk time. It SHALL default to 60 seconds. It SHALL be a whole number of seconds from 0 to 600. When the user tries to save another value, the app SHALL save nothing and mark the field with the accepted range.

#### Scenario: Larger buffer
- GIVEN the buffer is changed to 120 seconds
- WHEN departures are next shown
- THEN catchable departures are judged with 120 seconds
