# Test fixtures

Recorded from the live sites on 2026-12-13 in a build session (trimmed to keep the repo small):

- `shopify/egenolf-products.json`, `shopify/mie-products.json`: `/products.json` from Egenolf Gallery and Mie Gallery.
- `ronin/items-search.json`: Ronin Gallery SuiteCommerce `/api/items` search for "yoshitoshi moon".
- `shukado/artist-yoshitoshi.html`: Shukado artist listing (Shift_JIS).
- `scholten/thumbs-yoshitoshi.html`: Scholten Japanese Art Yoshitoshi inventory page.
- `artsanddesigns/search-yoshitoshi.html`, `artsanddesigns/view.html`: Arts and Designs of Japan artist search and one item page.
- `harashobo/search-tsuki-hyakushi.html`: Hara Shobo English keyword search.
- `kruml/feed.xml`: Richard Kruml WordPress RSS feed.
- `boc/observations.json`: Bank of Canada Valet FX observations.

Hand-made samples, to be replaced with real recordings when they exist:

- `email/*-sample.json`: saved-search alert emails in the shape the runbook saves them. No real alert emails had been received when these were written.
- `ebay/search-sample.json`: a Browse API `item_summary/search` response built from eBay's documented response shape, because no eBay credentials were available.
