# BMW Dash

A smart dash cam for a foldable Android phone (built for the Galaxy Z Fold 7). Not affiliated with BMW.

## Install
Download `BMW-Dash.apk` from the latest [release](../../releases/latest), open it on the phone and allow installing from that source.

## Features
- Rear-camera AI: vehicles, people, bikes, traffic lights and stop signs, with estimated distance and speed
- Lane overlay, lane position, departure and wrong-side warnings
- GPS speed, posted speed limit, road name and lane count
- Live road speed, traffic layer and incidents (free TomTom key, entered in Setup)
- 3D map, destination search, alternate routes and spoken turns
- Weather hazards, loop recording with clip lock and impact lock
- Layouts for the cover screen and the unfolded screen

- Make and model of the car ahead (your own Gemini or Claude key), with estimated speed and gap
- Collision, cut-in, pedestrian and object warnings with a full-screen alarm (the app cannot brake the car)
- Closure, incident, slow-traffic and speed-camera warnings, plus your own police and pothole reports
- Night view, crash prompt with one-tap 911 or text to a contact, break reminders and a trip safety score
- Large red / yellow / green indicator for the traffic light the camera is reading, with spoken hints
- Stronger lane finding: faded paint, shade, dash gaps; a dashed on-screen line means estimated
- Predictions for drivers ahead: cutting in, changing lanes, slowing, stopped, weaving
- Early warning of slow traffic, jams and closures further along (needs a TomTom key)
- Weather Mode (auto or manual rain/snow/fog): Clear View filter, earlier alerts, suggested speed, reminders
- National Weather Service alerts, rain/snow radar, forecast along the route, bridge ice and blocked-camera warnings
- Reads road signs (speed limit, stop, school and work zones and more) with on-device text recognition
- Tells parked, stopped and moving vehicles apart; follows only the signal for your lane
- Voice and live destination search, with a focused 3D guidance view
- 3D route arrows and turn signs drawn on the camera picture; Map button for small, large or hidden map; 3D route on/off button

## Glasses HUD (INMO GO3 and other display glasses)
Setup > **Glasses HUD** sends one short, silent notification line for the lens: `!! BRAKE !!`, `! RED LIGHT`,
`! OVER LIMIT 72 / 65`, `! LANE DRIFT`, `<< LEFT in 500 ft` and similar. Nothing is sent while the drive is calm, the
line is updated in place and cleared when the hazard passes. In the INMO app, allow notifications from BMW Dash,
then tap **Send a test line to the glasses**. Turn off the turn line if you use the glasses' own navigation.
Bluetooth adds a short delay, so keep spoken alerts on as the main warning.

## First drive
1. Mount the phone in landscape behind the windscreen with a clear view, where it does not block yours.
2. While parked, tap **Aim** and line up the horizon, lane centre and hood.
3. Tap **Setup** and paste a TomTom key from my.tomtom.com for live traffic.

Videos are saved to `Movies/BMWDash`. Recording runs while the app is on screen and has no audio.

## Limits
This is a driver aid, not a safety system. Distance, other vehicles' speed and lane readings are
single-camera estimates and get worse at night, in rain and on poorly marked roads.

## Data
OpenStreetMap contributors (Overpass, Nominatim), OpenFreeMap, OSRM, Open-Meteo, TomTom, Google MediaPipe.
Your location is sent to these services to fetch road information. If you add an AI key, pictures of the car ahead are sent to that provider. Search text goes to TomTom, Photon or Nominatim.

## 3D View, clean screen and heat

- **3D View** button (also in Setup): a drawn scene of what the front camera measures. Off shows the camera picture. It cannot see beside or behind the car, and positions are estimates.
- **Clean screen** (Setup, on by default): small danger banner instead of a covered screen, messages fade, controls hide while moving until you tap the picture.
- **Heat**: the app rests the detector when parked and slows down when the phone reports it is warm or hot.
- **Highway**: above about 50 mph the far road is checked at higher detail and signs are read more often.
