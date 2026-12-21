# Hus: one app for the house

Hus shows your LG, Bosch/Siemens (Home Connect), Airthings and SmartLife devices on one screen, using each brand's official API. SmartLife plugs and lights get an on/off switch. The others are status-only in this first version.

Keys and tokens are stored only in the app's private storage on your phone and are not included in backups.

## 1. Build and install

1. Install Android Studio (free) on your computer.
2. File → Open → choose this `Hus` folder. Let it sync. Accept any suggested updates to Gradle or plugins.
3. On the phone, turn on Developer options and USB debugging. Connect it by USB.
4. Press the green ▶ Run button. Hus will appear in your app drawer.

## 2. Get the keys (one-time, about 30 minutes in total)

Only set up the brands you want. Empty fields are skipped.

### LG ThinQ
1. Go to https://connect-pat.lgthinq.com and log in with your LG account.
   - Note: this only works with an LG email/password account, not Google or Facebook login.
2. Click "ADD NEW TOKEN". Give it a name and select every permission.
3. Copy the token (it's only shown once) into Hus → Settings → LG ThinQ.

### Home Connect (Bosch / Siemens)
1. Create a free account at https://developer.home-connect.com using the same email as your Home Connect app.
2. Go to Applications → Register application:
   - OAuth Flow: **Device Flow**
   - Home Connect User Account for Testing: your Home Connect email
3. Copy the Client ID and Client Secret into Hus, then tap "Log in to Home Connect" and approve the request in the browser.

### Airthings
1. Log in at https://consumer-api-doc.airthings.com/dashboard (or dashboard.airthings.com → Integrations → API).
2. Create an API client: Client Credentials flow, scope `read:device:current_values`.
3. Copy the Client ID and Client Secret into Hus.

### SmartLife (Tuya)
This one takes the most steps.
1. Create a free account at https://platform.tuya.com.
2. Cloud → Development → Create Cloud Project. Use data center **Central Europe**, development method "Smart Home".
3. In the project's Service API tab, make sure IoT Core and Authorization are added.
4. Devices → Link App Account → Add App Account. Scan the QR code with the SmartLife app (Me → scan icon). Your devices will appear.
5. Copy the Access ID and Access Secret from Overview into Hus. Leave Server as `openapi.tuyaeu.com`.
6. The free IoT Core trial has to be renewed now and then on the platform (free extension).

## Not included, and why
- **Roborock, BSK, Home V camera:** no official API.
- **Perfect Waste, Cookidoo, Tether:** not device control.

## Ideas for version 2
- Home screen widget with the most important values
- Start/stop for LG and Bosch appliances (needs "remote start" enabled on the machine)
- Zaptec charger (has an official API)
