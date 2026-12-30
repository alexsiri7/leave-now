# TfL API: what the live service does

Observed on 2026-12-22, 07:19 to 07:32 UTC (a weekday morning peak), against `https://api.tfl.gov.uk` with no app key. Everything below was seen in that window unless a source or another time is named. Recorded responses are in [`app/src/test/resources/tfl`](../app/src/test/resources/tfl).

## Which endpoint to use

| Mode (`modeName`) | Live departures | ID it needs | How far ahead |
| --- | --- | --- | --- |
| `bus` | `/StopPoint/{id}/Arrivals` | one stop, one direction: `490013766E` | 30 min |
| `tube` | `/StopPoint/{id}/Arrivals` | station: `940GZZLU…` | 30 min |
| `dlr` | `/StopPoint/{id}/Arrivals` | station: `940GZZDL…` | 28 min at most, often under 15 |
| `overground` | `/StopPoint/{id}/ArrivalDepartures?lineIds={line}` | station: `910G…` | 2 h |
| `elizabeth-line` | `/StopPoint/{id}/ArrivalDepartures?lineIds=elizabeth` | station: `910G…` | 2 h |

Line status, all modes: `/Line/Mode/{modes}/Status`, or `/Line/{ids}/Status` for named lines.

`/Line/{ids}/Arrivals/{stopPointId}` returns the same predictions as `/StopPoint/{id}/Arrivals`, limited to the named lines. It takes the same IDs and worked for all five modes.

## Predictions

### Bus, Tube and DLR: Arrivals

`timeToStation` is usable. It is whole seconds, and always equalled `expectedArrival - timestamp`. Three things to handle:

- **The array is not sorted.** Sort by `timeToStation`.
- **`timeToStation` counts from `timestamp`, not from now.** Responses are cached, so `timestamp` was between about 20 and 85 seconds old. Successive requests can even return an older copy. Compute the countdown from `expectedArrival`.
- **No predictions is `200` with `[]`**, the same answer as for an ID that is valid but the wrong kind (see [Stop IDs](#stop-ids)).

Tube and DLR stations with several platforms for one direction can list the same train once per platform. At Canary Wharf DLR each Bank train appears for platforms 5 and 6, a second or so apart.

Some Tube trains have no known destination: `destinationName` is absent and `towards` is `Check Front of Train`. `direction` can be absent too, and for buses `destinationNaptanId` is always empty.

### Overground and Elizabeth line: ArrivalDepartures

Arrivals does answer for both, but it is not safe for departures:

- **Trains starting at the station look as if they are about to arrive.** At Highbury & Islington, Windrush departures due from 40 minutes ahead had `timeToStation` 1 or 2. The real departure time was visible only as `timeToLive`, about 15 seconds early. Liverpool Street did the same for the Weaver line. The app would show these as due now.
- **Other departures are missing.** The Windrush departures at 07:24, 07:30, 07:41 and 07:54 were not in Arrivals at all. At Abbey Wood it listed 23 arriving trains and none of the 24 departures.
- **Cancelled trains are not marked.** Three Windrush arrivals that ArrivalDepartures reported as `Cancelled` were in Arrivals as ordinary predictions.
- **Rows come and go.** Over 23 successful polls the Highbury & Islington list switched between about 72, 55 and 38 rows.

At a through station, such as Canary Wharf on the Elizabeth line, the two endpoints agreed closely.

ArrivalDepartures has its own shape:

- `lineIds` is required: without it the answer is `404`. It accepts several lines, but **rows have no line field**, so ask for one line per request when the line matters.
- It serves only these two modes. `victoria` and `dlr` gave `400` with the plain text `line id victoria is invalid`.
- There is no `timeToStation`. Use `estimatedTimeOfDeparture - now`. `minutesAndSecondsToDeparture` is a string without zero padding (`5:0`) and can be empty.
- A train that ends here has no `scheduledTimeOfDeparture`; leave it out of departures. A train that starts here has no `scheduledTimeOfArrival`.
- `departureStatus` was `OnTime`, `Delayed` or `Cancelled`, sometimes with a `cause`. A cancelled train has no `estimatedTimeOfDeparture`, but its `minutesAndSecondsToDeparture` can still count down, so check the status first.
- **A `Delayed` train can also lack `estimatedTimeOfDeparture`**, with `minutesAndSecondsToDeparture` empty. It has not been cancelled, but there is no countdown to show: only `scheduledTimeOfDeparture`, which may already have passed.
- `platformName` is `Platform Unknown` for trains further ahead.
- There is no `id` and no `vehicleId`.
- Two of 22 polls at Highbury & Islington returned about 20 fewer rows than the ones around them. One missing refresh does not mean a train is gone.

## Following one vehicle: `vehicleId` and `id`

| Mode | `vehicleId` | `id` |
| --- | --- | --- |
| Bus | registration plate, such as `LTZ1482` | one per vehicle, line and stop |
| Tube | 3-digit set number; not unique | one per set number, line and station |
| DLR | always `""` | one per station, shared by every train |
| Overground, Elizabeth line (Arrivals only) | 15 digits starting with the date, such as `202612228736593`; one per train that day | one per train and station |

`id` never changed for the same vehicle, line and stop during 11 minutes of polling every 28 seconds or so. It says nothing that `vehicleId`, `lineId` and `naptanId` do not, so it is not a way around a weak `vehicleId`.

The forum reports hold:

- **Bus IDs are registration plates:** [confirmed](https://techforum.tfl.gov.uk/t/how-do-i-uniquely-identify-a-vehicle/461). Every bus kept its plate through polling and none dropped out early.
- **Tube set numbers repeat across lines:** confirmed. 127 set numbers were in use on more than one line at once; `003` was on the Central, District and Northern lines.
- **[`000` for several trains](https://techforum.tfl.gov.uk/t/northern-line-000-vehicleids-in-the-unified-arrivals-feed/1351):** confirmed, but on the Metropolitan and District lines. No Northern line train had it in this window. At Harrow-on-the-Hill four `000` trains shared one `id`.
- **[DLR has no vehicle identity](https://techforum.tfl.gov.uk/t/dlr-arrivals-ids-all-the-same/3425):** confirmed. 270 predictions on the whole line had 45 different `id` values, one per station.

Two more Tube traps:

- **One train can be listed under two lines at once.** At King's Cross five set numbers appeared as both `metropolitan` and `hammersmith-city`, on the same platform, usually within 2 seconds of each other, with a different `id` for each line. Most had no destination yet. A list of departures would show the train twice.
- **Trains can go missing for a poll and return**, and the same set number can be listed twice at a station for the outward and return trips.

For Overground and the Elizabeth line, follow a train by line, destination and `scheduledTimeOfDeparture`, because ArrivalDepartures gives no identity. The scheduled time stayed fixed while the estimate moved.

## Where a bus is

TfL gives no positions of buses, only when it expects each one at its next stops: `/Vehicle/{plate}/Arrivals` (2026-12-28, 19:36 to 19:38 UTC, 15 buses on routes 73 and 25, each asked twice about 20 seconds apart).

- The rows are those of `/StopPoint/{id}/Arrivals`, for about 30 minutes ahead: 7 to 27 of them, 6 to 25 kB. No stop came twice in one answer. Every one was on a route of the line in [Route/Sequence](#routes), which has its position.
- **A stop can be missing.** Both directions of route 73 lacked Penton Street, and outbound 25s lacked Regents Canal.
- **Expected times can disagree with the order of the route**: `LTZ1536` was expected at the 13th stop before the 11th.
- **One answer can go round the end of the route**: `LTZ1207` had 20 outbound calls and then 7 inbound ones.
- **Calls that have passed stay listed**, up to 51 seconds after their time. `timestamp` was 31 to 54 seconds old.
- A bus waiting at its first stop has that as its next call, up to 15 minutes ahead.
- An unknown plate is `200` with `[]`. Several plates separated by commas are accepted.
- Between neighbouring stops, the predictions give 2.4, 3.3 and 4.5 m/s in a straight line (quartiles of 206 pairs). The stops were 266 m apart in the middle, and 547 m at most.

So the app counts the stops to the user's by expected time, not by place on the route, and leaves out calls whose time has passed. It draws the bus on the straight line to its next stop from the one before that on the route. It left that one when TfL expected it there, or if TfL no longer lists that, it runs at 3 m/s. There is no bus when the user's stop is no longer among its calls, or when the last answer is over 150 seconds old.

## Stop IDs

A search result is not always an ID that departures accept.

| Search result ID | What it is | Departures |
| --- | --- | --- |
| `940G…`, `910G…` | station with one kind of service | works directly |
| area code + more, no `G` after the code, such as `490013766E` or `1500IM2417` | one bus stop, one direction | works directly |
| area code + `G…`, such as `490G…` or `150G…` | group of bus stops | `200` with `[]`: resolve it |
| `HUB…` | interchange of several stations and stops | `200` with `[]`: resolve it |

Nothing in the empty response says that the ID was the wrong kind, so check the prefix before saving a stop.

The area code is the first three digits: `490` is London, and TfL also lists bus stops in areas outside it, such as `150`, `210`, `240` and `400`. Their IDs are not all the same shape. This was seen at 15:49 UTC the same day, when `1500IM2417`, `150042012001` and `210021903892` answered Arrivals with predictions.

**To resolve a `HUB…` or bus group ID**, call `/StopPoint/{id}` and walk `children`, which nest. Choose by ID prefix and `modes`:

- `940G…` or `910G…` with `tube`, `dlr`, `overground` or `elizabeth-line`: a station
- three digits other than `910` or `940`, not followed by `G`, with `bus`: one bus stop

Do not choose by `stopType`: `490000333Z` (seen about 14:25 UTC) is `NaptanRailAccessArea`, yet it is a bus stop with live arrivals. Platform and entrance children (`9400…`, `4900…`) do not work with Arrivals. At Liverpool Street some entrances list `tube`, but none lists `bus` (18:18 UTC).

**The root of the answer can be a parent of what was asked for.** `490G000803` returns the whole hub (`HUBCHX`), and the station `910GLIVST` returns `HUBLST` (18:18 UTC), so find the requested ID in the tree first.

**One station ID can serve two modes** (seen about 14:25 UTC). `910GLIVST` and `910GSTFD` are both Overground and Elizabeth line. Liverpool Street also has `910GLIVSTLL`, for the Elizabeth line only.

**`lineModeGroups` on the station gives the `lineIds` for ArrivalDepartures**, such as `weaver` for `overground` at `910GLIVST` (18:18 UTC).

**`lineModeGroups` and `lines` on the stop itself give the lines that serve it**, for all modes. At 8 stops, every name in `lines` was the one Arrivals uses (2026-12-26, about 15:37 UTC). They include lines that are not running now, such as night buses at `490013766E`.

**To tell bus directions apart**, use `stopLetter`, `indicator` (`Stop G`) and the `Towards` entry in `additionalProperties`. Search results for a single stop usually carry `towards` as well, but not always: `490000138N` had none (18:18 UTC). Groups do not.

None of these is certain to be there, or to differ. From the 21,029 bus stops listed under `/StopPoint/Type/NaptanPublicBusCoachTram` between 18:11 and 18:17 UTC:

- **`stopLetter` is not always a letter.** It can hold an arrow (`->N`, `>N`), a position (`before`, with the `indicator` `just before`) or a house number (`155` with `opp 155`, `167` with `o/s 167`). It can also be absent.
- **Some stops have no `Towards`.** `CompassPoint` in `additionalProperties` gives the heading (`N`), but can be absent too. `490000333Z`, which is not in that list, has no letter either (about 14:25 UTC).
- **Two stops of one pair can share them.** `490008169N` and `490008169S` have the same `Towards` and opposite headings. `490004046W` and `490004046ZZ` are both `Stop C`, also with the same `Towards`. `490012953W` and `490012953W1` share `Towards` and heading, so only the ID tells them apart.
- **The two directions of a stop can come separately**, with no group to join them. `2400A035790A` and `2400A035800A` (Leyton Cross) have the same name and `Towards`, no letter, and different headings. `/StopPoint/{id}` returns each one alone (18:36 UTC), so nothing in the answer shows that the other exists.

Search returns `200` with an empty `matches` when nothing is found. `?modes=` limits results by mode, but a hub that matches is still listed with all its modes.

## Journeys

`/Journey/JourneyResults/{from}/to/{to}` accepts station and stop IDs, `lat,lon`, and `icsId` values from search.

- **`HUB…` IDs do not work here.** They are read as free text, which usually gives `300`. Coordinates work, as does the `icsId`. The app sends only coordinates. Starting from an ID usually leaves out the first walk, while coordinates gave one, with its distance, every time (2026-12-24).
- **Coordinates that TfL cannot place give `300`**, with a `DisambiguationResult` instead of journeys and nothing to choose from, as for `0.0,0.0`. Others far from London, such as in Paris, gave `404` (2026-12-27, about 06:00 UTC).
- **No journey is `404`** with a JSON body, also when both ends are the same place (2026-12-24).
- **`:`, `<`, `>`, `*` or `%` in a place gives `500`**, even when encoded. An encoded `/` gives `404`, and so does `+`, as in `Bar+Block` (2026-12-24).
- **Times have no zone** (`2026-12-22T07:21:00`), unlike Arrivals, which uses UTC with `Z`. They are London local time: the first Victoria line train from King's Cross is at 05:29 for a date in July and one in January alike (2026-12-24). UTC would give 04:29 in July. When the clocks go back, 01:00 to 02:00 comes twice and nothing says which is meant; the app reads it as the first.
- **`date`, `time` and `timeIs` plan for another time than now**: `yyyyMMdd` and `HHmm`, in London time, with `Departing` or `Arriving` in any case. All of this was tried on 2026-12-27, about 09:40 UTC:
  - With `Arriving`, every journey arrived at or before the time. A walk alone was timed back from it at TfL's own pace.
  - Arriving by 00:10 gave journeys that start at 23:35 the day before, with the right date on every leg.
  - It plans about a year ahead. 2027-12-18 was answered, but 2027-12-26 and later gave `500` with `An internal server error occurred.`
  - **It also plans for the past**: yesterday and a week ago gave `200`. A month ago gave `400`, `Date cannot be more than 7 days in the past.`
- **A followed way can be found again by its own start.** Asking for `Departing` at a journey's `startDateTime` gave the same journeys as asking for now had (3 of 3), also just after that minute had passed. The same `Arriving` request gave the same answer three times within about 3 minutes. Asking for now later on can leave the way out, because TfL walks at its own pace (2026-12-28, 03:40 UTC).
- **`departureTime` of a bus can hold some of its delay**, while `scheduledDepartureTime` does not: an N20 at 03:52 was timetabled for 03:48. Compared with the live departures, a planned bus that was listed came from 2 minutes early to 1 minute late. For the others, the nearest live bus of the line was 26 to 30 minutes before or 14 to 18 minutes after the plan, or there was none, so a planned bus that is not listed is not cancelled (15 night buses, same time).
- **`duration` is minutes; `distance` is metres** on walking legs. On transit legs `distance` was a small number that is not the ride length.
- **With `mode=walking` the answer is the walk alone**, one journey of one leg, with `distance` along the streets. It was 4 to 18 kB and took about 0.4 s (2026-12-26). Beyond about 2 to 3 km it is `404`, also with `maxWalkingMinutes=120`.
- **`path.lineString` of a leg is a string that holds JSON**: `"[[51.53247, -0.11993],[51.53246, -0.11993],…]"`, latitude first. It starts at the nearest street, which was up to 97 m from the position asked for.
- **Give a saved stop's coordinates for its walk, not its ID.** With an ID, TfL picks another part of the interchange: the path ended up to 274 m from the stop, and in 19 of 20 cases the distance was shorter, by up to 355 m. With coordinates it ended within 12 m every time (10 stops of all five modes, each from two sides, 2026-12-26).
- **National Rail appears by default.** Pass `mode=tube,bus,overground,elizabeth-line,dlr,walking` to leave it out.
- **TfL can fill its answer with one kind of transport.** From King's Cross to Canary Wharf by 09:00, all modes gave three journeys by rail, though there was one by the 214 and the 135. From the British Museum to Tower Bridge, all modes gave three by bus, though there was one by the Central and District lines. So the app asks with all modes, with `mode=bus,walking` and with `mode=tube,overground,elizabeth-line,dlr,walking`, and since 2026-12-28 with `mode=walking` too, all at once. Tried between 8 pairs of public places, for now and for arriving by 09:00 on 2027-01-05 (2026-12-27, 23:20 to 23:23 UTC):
  - Bus alone and rail alone gave only those modes, or a walk alone.
  - All modes are needed as well. Amersham to New Addington takes both rail and bus, and was `404` for either alone.
  - `404` for one kind means that there is none by it.
  - A short trip has the walk alone in each answer.
  - Late at night, rail alone gave the first trains of the next morning.
  - Each answer took 0.6 to 6.8 s and had at most 4 journeys. The three together had at most 9, by 6 different ways.
- **A bus stop ID is treated as a place to start from.** From stop `490013766E` the planner offered the Tube at Charing Cross.
- **To look up departures for a leg:** for rail use `departurePoint.naptanId`; for buses use `departurePoint.individualStopId`. On bus legs `naptanId` is sometimes absent or a `490G…` group, and on rail legs `individualStopId` is a platform, which returns `[]`. A rail leg can lack `naptanId` too, such as the Elizabeth line at Liverpool Street; the platform names the station: `9100LIVSTLL0` is in `910GLIVSTLL` (2026-12-24).
- The line is `routeOptions[].lineIdentifier.id`.
- Coordinates are turned into the nearest street address in `commonName`. Do not log it.

### Looking up an address

TfL has no address search that we know of, but the planner finds addresses, postcodes and named places when they are one end of a journey. `searchAddresses` in `TflClient` sends the text as the start and a fixed public place, Trafalgar Square (`51.508000,-0.128100`), as the end, never the user's position. Tried without a key on 2026-12-27, 04:21 to 04:32 UTC, with about 140 requests, all for public buildings, streets and made-up text:

| Text | TfL's own answer |
| --- | --- |
| A full postcode alone | Understood for 33 of 34, in any case, with or without the space. The miss was `EC3N 1JY` |
| House number, street and postcode (27 tried) | The house: 12. Only the street: 1. A stop or station 0.2 to 0.9 km off: 3. **Miles away: 3**, such as Dorking Railway Station for `1000 Dockside Road, London E16 2QU`. Nothing: 8, one of them as a `404` |
| House number and street, no postcode (38 tried) | The house: 12. The street, or streets of that name: 6. A stop or another street: 8, such as Tonsley Street in Wandsworth for `160 Tooley Street`. Nothing: 12 |
| A street alone | Always found. For one in several boroughs, an option for each, 20 options at most |
| A named place | The place, the stop of that name and lesser matches. Small typos still work |
| Text it does not know | No options, or weak ones. **A few still give a place as if understood**, such as `zzzzzz` |

- **Understood text gives `200` with journeys.** The place is the `departurePoint` of the first leg of the first journey, with `commonName`, `lat` and `lon`. The answer can be 260 kB.
- **Otherwise it is `300`**, with the places in `fromLocationDisambiguation.disambiguationOptions[].place`. For unknown text `matchStatus` is `notidentified`, or `list` with an empty list.
- **`commonName` holds the borough or district too.** Among options it comes first: `City of Westminster, Buckingham Palace`. In a `200` it comes last after a street or an address in capitals, `96 EUSTON ROAD, Camden Town (London)`, and first otherwise. Postcodes have none, and nor did any stop in a `200`.
- **`icsCode` tells a stop from the rest.** In a `200`, `99999997` stands for a house, street, place or postcode, and among the options those have no `icsCode`. Any other code is a stop. Two stops (`Wood Green High Road`, `London Bridge Borough High St`) had a code but neither a `naptanId` nor an `individualStopId`. `placeType` can be `StopPoint` for a street too, but `PointOfInterest` is always a named place.
- **The same place in a stop search has that code as its `icsId`.** This held for every result that shared a stop ID, over 15 texts (about 06:00 UTC). It also matched where the IDs differ: Victoria (`HUBVIC` and `4900000248S`), Heathrow Terminal 5 and Canary Wharf station. All stops of an interchange have the same code, so a station matches its bus stops, up to 249 m away. **A search for `London Bridge Station` lists only those bus stops**, because the station's entry there is `London Bridge`; only `modes` tells them apart. Beside those that a stop search gives, the planner lists `coach`, `tram` and `replacement-bus`, and `national-rail` for seven of the Overground stations tried, such as Chingford and Walthamstow Central, where the stop search gives only `overground`, or that with `tube` and `bus`. It leaves `modes` out in a `200`, and sometimes among options.
- **A stop search gives one name to stops far apart**, without `towards`: three called `Waterloo Road` are 1, 10 and 22 km from Trafalgar Square, and four called `Euston Station` are one interchange.
- Streets and addresses are in capitals, and named places are not. With the kind and the borough, no two results of one answer looked the same.
- **A house is placed at or near its postcode**, 0 to 83 m from it in the answers seen.
- **`matchQuality`** goes up to 1000. Typos got 810 to 996, a real place with extra words 685, and text that names no place at most 495.
- Some starts of a postcode (`SW1A`) give one option named `, `. Others give streets: 20 for `NW1`.
- **A postcode TfL does not know can give another one as if understood**: `NW1 9ZZ` gave `TW1 9ZZ`, in Twickenham, and `N1 9ZZ` gave `EN1 9ZZ`. Most give the option named `, `. Compare the name with what was asked for.
- `404` means that no journey could be planned. One address got it (`222 Upper Street, London N1 1XR`).
- With `mode=walking` alone, understood text more than 2 to 3 km from the other end is `404`, which loses the place. Ask for all the modes.
- Most answers took 1 to 3 seconds, a few 8 to 13.

What `searchAddresses` does about it, with 1 to 3 requests:

- When the text holds a postcode, it asks for that as well and keeps only matches within 150 m of it. The right houses were at most 83 m away, and the nearest wrong match 189 m. When none is left, the result is the postcode. **When TfL does not know the postcode, or gives another one, the matches are not checked**. This located all 27 full addresses: 12 as the house, 14 as the postcode and 1 as the street. Results that were checked are marked (`isAtPostcode`), unless the text holds two different postcodes. An address from another app goes straight to the ways there only when its one result is marked and the text was short enough to be read whole.
- When TfL gives at most one match and that does not have the house number, it asks for the street without it. For `197 Mare Street Flat 2 London` that is `Mare Street London`.
- The number of a flat, unit, floor or the like does not count as the house's: for `Flat 1, 35 Wellington Street` TfL gave `Wellington House (Greenberry Street 1)` (about 04:49 UTC), where only the flat's number agrees. It does count when it is the only number and a name follows it, because TfL gave `96 EUSTON ROAD` for `Top Flat 96 Euston Road` (about 05:05 UTC). So for `Flat 1 Trinity House` a match with a 1 in its name is kept.
- A `404` counts as nothing found.
- It leaves out matches with a `matchQuality` below 500, and those without a letter or digit in the name.

**Without a postcode, an address often gives only its street**, and the street's one point can be far along a long road. Some give another place: `1 Brixton Hill` gives 1 Brixton Hill Place, and `100 London Road, Morden` gives stops near that road.

## Routes

`/Line/{id}/Route/Sequence/all?serviceTypes=Regular` tells where a line's trains or buses call, in both directions (2026-12-24). It returned exactly the routes of `inbound` and `outbound` together for all 17 lines tried. It is needed because neither `direction` nor the destination says enough: DLR trains from Canary Wharf to Bank and to Stratford are both `inbound`, and Northern line trains to Morden go by two branches.

- `orderedLineRoutes[].naptanIds` are the stops of each route, in order. `name` ends with the branch when there are two: `Edgware  &harr;  Morden  via Bank `.
- Take the names and positions (`lat`, `lon`) of the stops from `stopPointSequences[].stopPoint[]`. `stations` lists `HUB…` IDs instead.
- A departure's `destinationNaptanId` is not always the ID on the route: Mildmay trains go to `910GCLPHMJ1`, and the route ends at `910GCLPHMJC`. Compare names as well.
- **Do not choose a route by a train's `direction`.** At King's Cross, eastbound Circle line trains say `inbound`, but the inbound route goes west from there. District line trains to Tower Hill at Sloane Square contradict it too. Prefer the routes that end at the train's destination: that agreed with the platform's eastbound or westbound for every Circle line train seen.
- **A line without routes is `404`**, as for `ul1`.
- A bus route lists single stops (`490000129D`), not groups.
- The largest answer seen was 666 kB, for the N9 bus.

What the departures listed for a leg, and how often they come, cannot tell from TfL's data:

- **Tube, bus and DLR departures have no timetabled time**, so TfL's own choice can appear as an earlier departure once its live time moves forward.
- A bus that ends before the end of its route can still count.
- A fast Metropolitan line train can count for a stop that it skips.
- A bus on another route that uses a different stop of the same name does not count, because TfL's next leg may not start there.
- At Edgware Road, a Circle line train to Hammersmith may be starting its circle or finishing it, so one that TfL lists as `circle` does not count there. On 2026-12-23 and 24 TfL listed all of them as `hammersmith-city` instead, and those can still count, even one that is only starting its circle. Those starting were on `Platform 3` and appeared only once at the platform; those finishing were on `Westbound - Platform 4`.
- The Piccadilly line's routes list Turnham Green, but its trains run past from about 06:55 to 22:25 (Monday to Thursday). Live departures there list them all the same: 18 on 2026-12-23 at 16:02 UTC. The app asks the [timetable](#timetable) instead, for legs that start or end there. As nothing links a live train to its timetabled one, a train counts only if every one that it could be calls, from 10 minutes before its live time to 2 minutes after. Its limits, from TfL's timetable at Hammersmith:
  - Just after 22:25 it can miss trains that call, up to three when they are on time.
  - Just before 06:55 it can miss a train that calls and runs a few minutes late: the 06:51 from 2 minutes late.
  - It can miss one running over 10 minutes late when trains are sparse.
  - A train that runs past can be listed when it is more than 2 minutes early around 06:55, or more than 10 minutes late around 22:25.
  - On Saturday and Sunday mornings the same happens at about 06:50 and 07:50.
  - **With a `Daily` answer it misses many more trains that call**, mostly before 07:50, just after 22:25 and after midnight. Against the weekly timetable, that was 16 of 57 on Monday to Thursday, 33 of 75 on Friday, 39 of 80 on Saturday and 18 of 44 on Sunday. The app then leaves those out, and keeps the answer until it restarts. No train that runs past was let through when on time. It is not known which of the two answers matches the trains that run, nor whether `Daily` comes on ordinary days.

## Timetable

`/Line/{id}/Timetable/{from}/to/{to}` lists every train that leaves a station in the direction of another, with the stations it calls at (2026-12-25, about 10:37 UTC, Piccadilly line only). It works for buses and the Victoria line too, but was refused for the Elizabeth line (one request each, 2026-12-30). A bus route's schedules were called `Monday to Friday`, `Saturday` and `Sunday`. Those of night buses are called `Mo-Th Nights/Tu-Fr Morning` or `Sunday Night/Monday Morning`, and belong to the day that the night begins on.

- **It includes trains that run past `to`**, but not those that run past `from`. To learn which trains call at Turnham Green, ask from a station before it.
- `knownJourneys[]` has when each train leaves, and an `intervalId`. The `stationIntervals[]` entry with that `id` lists its calls, with `timeToArrival` in minutes after leaving.
- **`hour` runs past 24** for trains after midnight, which belong to the day before. Times are London time.
- **The days are only in the schedule's `name`**: `Monday - Thursday`, `Friday`, `Saturday (also Good Friday)` and `Sunday`. The same URL sometimes returned a single schedule called `Daily` instead; the app takes that as every day, which [misses trains](#routes).
- Nothing marks other public holidays, so the app uses the ordinary weekday then.
- An answer is 165 to 330 kB, or 8 to 15 kB compressed.

## Line status

`/Line/Mode/{modes}/Status` is the right endpoint. It returns every line with `lineStatuses`, each holding `statusSeverity`, `statusSeverityDescription` and, when service is not good, `reason`. `statusSeverity` 10 is Good Service. A line can have more than one status.

**At night nearly every line has 20, `Service Closed`**, with a reason that says when it resumes, so that does not rule out its first train. The journey planner leaves out planned and part closures by itself: it went around the Waterloo & City line's `Planned Closure`, and gave `404` for a part of the District line that was closed (2026-12-28, 03:40 UTC).

`/Line/Mode/{modes}/Disruption` does not return `lineStatuses`. It lists disruptions with a `description` and **no line ID**, only the line's name inside the text.

Bus status works too, but is 580 kB for 676 routes. Ask for the routes on screen with `/Line/{ids}/Status`.

`/Line/{ids}/Status` (2026-12-26, 13:06 to 13:09 UTC), which the app asks every 2 minutes for the lines on screen:

- It takes up to at least 60 lines of any modes, separated by commas. 60 bus routes were 55 kB.
- **It leaves out a line it does not know, without an error.** Only when it knows none of them does it answer `404`.
- **Do not filter by `validityPeriods[].isNow`.** It was `false` on Tube and rail closures that were in force.
- Every status other than good had a `reason`, with 169 to 785 characters for buses. Several bus routes often share one.
- A line can have the same status twice for different reasons, such as two `Part Closure`s on the District line.

## App key and limits

**It works without a key, at 50 requests in 60 seconds.** Once about 50 had been answered within a minute, the next was refused:

```
HTTP/2 429
retry-after: 15

{ "statusCode": 429, "message": "Rate limit is exceeded. Try again in 15 seconds." }
```

The limit is a rolling window: requests began to succeed again as older ones aged out. The count includes every endpoint. The status of all the lines on screen adds one every 2 minutes, and one whenever a new line appears. A trip and the bus on the map send only while fewer than 30 requests went out in the last minute, whoever sent them. That leaves 20 for an alarm, searches and journeys, which never wait.

While the user types in a search, each pause of 0.6 s after 3 letters or more asks for stops with one request and for addresses with 1 to 3.

Planning a journey sends four requests, and three more with an arrival time, for journeys that arrive a little after it. The selected way asks for the timetable of each of its rides, once while the app runs unless it fails. When it leaves now, it is planned again every minute while the page is open, and the page with its ways then asks for the departures from each stop where one starts, which were at most 4 stops and so 8 requests a minute, or more for an Overground stop with several lines. It asks once for the routes of each line, of which there were at most 11, and once for their status. That comes to about 24 requests in the first minute (from the answers of 2026-12-27 above).

A followed journey is checked every 5 to 10 minutes from 2 hours before the time to leave. After its live departure drops, or comes to make the user late, it is checked again as often as an alarm refreshes, every 30 seconds to 2 minutes, until TfL has answered a check. That holds after a `429` too, whose `retry-after` a check does not wait for. A check sends the four requests of planning, one for the status of the lines and one for the departures from the first stop. When the way no longer works it plans once more, and may ask for the status of new lines and for the departures from another stop, so it sends about 12 at most. The first check from a new position can plan once more too, for the time to leave from there. For a train it also asks for the routes of its lines, once while the app runs. Once a live departure is followed, its stop is asked as for an alarm. While the page of a journey by a live bus is open, it asks where the bus is every 30 seconds, which is 2 requests a minute, and once for the routes of its line while the app runs. It waits while 30 or more requests went out in the last minute.

A trip asks for the departures from the stop of its next ride every 30 seconds, also with the screen off, from 30 minutes before that ride until the user is on it. That is 2 requests a minute, or more for an Overground stop with several lines, and it waits while 30 or more requests went out in the last minute. For a train it then asks for the routes of the lines that its departures are listed under, and for a Piccadilly line ride from or to Turnham Green for the timetable, each once while the app runs and without waiting. For the line of the current or next ride, it also asks once while the app runs for its routes, waiting in the same way, so it knows the stop before the user's. While the page of the trip is open, a live bus is asked for as on the page of a journey. A trip plans nothing and does not ask for the status of lines.

With a key, TfL publishes [500 requests a minute](https://api-portal.tfl.gov.uk/faq). This was not tested.

**A wrong key also gives `429`**, with the plain text `Invalid app_key is provided.` and no `retry-after`. Backing off will never fix that, so tell the two apart by the header and show the user that the key is wrong.

After repeated refusals, `429` can also come with an HTML page or plain text and a longer `retry-after`: 51 seconds was seen, and a request sent 55 seconds later was refused too (2026-12-27).

Other errors: an unknown stop or line is `404` with a JSON body holding `message`. Error bodies are not always JSON, so read the status code before parsing.

## Fixtures

Every value is as TfL sent it. Trimming only removed array entries and fields, and some files were sorted by time. Do not rely on file order for arrivals: `arrivals-bus`, `arrivals-dlr`, `arrivals-tube-vehicle-000`, `line-arrivals-bus` and `line-arrivals-hampstead-northern` are not in `timeToStation` order. The `departures-*` files are in scheduled order, except `departures-highbury-mildmay`.

| File | Shows |
| --- | --- |
| `search-kings-cross`, `search-canary-wharf` | a hub, single bus stops and bus groups |
| `search-covent-garden`, `search-hampstead-heath` | a Tube and an Overground station usable directly |
| `stop-point-canary-wharf-hub`, `stop-point-trafalgar-square-hub` | resolving a hub; two bus directions in one group |
| `stop-point-liverpool-street-hub` (about 14:25 UTC) | a station serving two modes, `lineModeGroups`, a bus stop with no `Towards`, a platform and an entrance |
| `stop-point-liverpool-street-tube-lines` (2026-12-26, about 15:37 UTC) | the lines that serve a Tube station, with their names |
| `stop-point-bus-stop`, `stop-point-bus-stop-access-area` (about 14:25 UTC) | one bus stop; one whose `stopType` is not a bus stop |
| `stop-point-loughton-station` (15:49 UTC) | bus stops outside London inside a Tube station, with their group, platforms and an entrance |
| `stop-point-stratford-city-bus-station` (17:53 UTC) | bus stops with an arrow or nothing as `stopLetter`, two facing the same way |
| `stop-point-highlands-avenue`, `stop-point-st-thomas-drive` (18:18 UTC) | stops with the same `Towards`: with opposite headings; with the same heading |
| `stop-point-leyton-cross-south-west`, `stop-point-leyton-cross-north-east` (18:37 UTC) | two directions of one stop that have no group and are returned separately |
| `arrivals-bus`, `arrivals-tube`, `arrivals-dlr` | predictions for each mode |
| `arrivals-tube-vehicle-000` | several `000` trains with one `id` and no destination |
| `arrivals-overground`, `arrivals-elizabeth` | Arrivals at a through station |
| `arrivals-overground-terminus` | trains starting here shown as 1 second away |
| `arrivals-hub-empty` | `[]` for a hub ID |
| `line-arrivals-bus`, `line-arrivals-tube` | the per-line endpoint |
| `departures-overground` | cancelled trains, and trains ending or starting here |
| `departures-elizabeth`, `departures-elizabeth-terminus` | delayed trains, one with a cause; a terminus, with a delayed train that has no estimate |
| `journey-stop-to-stop`, `journey-coordinates`, `journey-bus` | journeys (map paths, walking steps, obstacles and the `lines` list removed) |
| `journey-walk` (2026-12-26, 13:52 UTC) | a walk between coordinates, with its map path (walking steps, obstacles, `lines`, `searchCriteria` and `journeyVector` removed) |
| `journey-paths` (2026-12-26, about 19:20 UTC) | a journey by two lines, with the map path of every leg (walking steps, obstacles, `path.stopPoints`, `lines`, `stopMessages`, `searchCriteria` and `journeyVector` removed) |
| `journey-arriving-after-midnight` (2026-12-27, about 09:37 UTC) | journeys that arrive by 00:10 on the 29th and start on the 28th (map paths, walking steps, obstacles, `lines`, `stopMessages` and `journeyVector` removed) |
| `journey-none` (2026-12-24, 08:19 UTC) | the `404` answer when there is no journey |
| `address-postcode`, `address-house`, `address-elsewhere-postcode`, `address-elsewhere` (2026-12-27, about 04:30 UTC, like all `address-*`) | understood text: `SW1A 2AS` and `70 Whitehall` with it; `E16 2QU` and `1000 Dockside Road` with it, which TfL takes for a station in Dorking (only the first leg of one journey) |
| `address-other-postcode` (about 04:42 UTC), `address-stop`, `address-flat-number` (about 04:49 UTC) | understood text: `NW1 9ZZ`, taken for `TW1 9ZZ`; `Canary Wharf Underground Station`, a bus stop without a `naptanId`; `Flat 1, 35 Wellington Street`, taken for another house, as is `Flat 1 Trinity House, 35 Wellington Street` (only the first leg of one journey) |
| `address-streets`, `address-named-place` | options for `35 Wellington Street`, in two boroughs, and for `British Museum`, with its bus stop |
| `address-no-options`, `address-street-only` | `197 Mare Street`, which TfL does not find, and `Mare Street` |
| `address-unknown`, `address-weak`, `address-blank-name` | `xj9kq`, `blorptang` and `SW1A`: no options, weak ones, and one named `, ` |
| `journey-no-naptan-id` (2026-12-24, 08:26 UTC) | a rail leg that names only its platform |
| `route-sequence-northern-inbound`, `route-sequence-dlr-inbound`, `route-sequence-elizabeth-inbound`, `route-sequence-mildmay-outbound` (2026-12-24, about 08:25 UTC) | where a line's trains call |
| `route-sequence-metropolitan` (2026-12-24, 22:00 UTC) | the same, in both directions |
| `route-sequence-73` (2026-12-28, 19:36 UTC) | the stops of a bus route with their positions, in both directions |
| `vehicle-arrivals-73`, `vehicle-arrivals-73-turning` (2026-12-28, 19:36 UTC) | the next stops of one bus: with one left out and two out of order; round the end of the route |
| `timetable-piccadilly-hammersmith` (2026-12-25, about 10:37 UTC) | which trains call at Turnham Green, by day |
| `line-arrivals-hampstead-northern` (2026-12-24, 08:21 UTC) | trains by both Northern line branches |
| `departures-highbury-mildmay` (2026-12-24, about 08:25 UTC) | trains to Clapham Junction, under two IDs, and some that end before it |
| `line-status`, `line-disruption` | good service, severe delays and a suspended line |
| `line-status-closures` (2026-12-26, 13:06 UTC) | a line with two closures, and one with good service |
| `error-unknown-stop` | a `404` body |
