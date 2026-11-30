# KhetNiti (खेतनीति)

A Hindi app for Haryana farmers:
- **आज के भाव**: today's mandi prices for horticultural crops, by district
- **भाव का रुझान**: price trends from the price history collected here
- **फसल योजना**: crop and intercrop plans (conservative, balanced and aggressive) for your land, soil and irrigation

## Data
data.gov.in only answers requests from India, so the **app fetches prices itself** on the phone. It gets today's Haryana prices, plus the last 14 days and two days a month for the past year, and keeps that history on the phone.

The data.gov.in API key is entered once in the app on each phone and stored only there. It is never put in this repository or in the APK.

`data/crops.json` (also bundled in the app) is the crop table: yield, cost, season, soils and intercrops. It's a draft awaiting expert validation.

`collector/` is an optional collector for a computer in India (manual run only). It doesn't work on GitHub's servers.

Prices are in ₹ per quintal, as reported by Agmarknet.
