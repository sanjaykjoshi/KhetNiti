# KhetNiti (खेतनीति)

A Hindi app for Haryana farmers:
- **आज के भाव**: today's mandi prices for horticultural crops, by district
- **भाव का रुझान**: price trends from the price history collected here
- **फसल योजना**: crop and intercrop plans (conservative, balanced and aggressive) for your land, soil and irrigation

## Data
`collector/collect.py` runs twice a day on GitHub Actions. It pulls Haryana prices from the Government of India's open data (data.gov.in, Agmarknet) and saves the history to `data/raw/`. It also writes `data/app.json`, which the app downloads.

The API key is stored as the repository secret `DATA_GOV_KEY` and never in code.

Prices are in ₹ per quintal, as reported by Agmarknet.
