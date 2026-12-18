# moonwatch

Watches dealers, auction alerts and marketplaces for prints from Yoshitoshi's *One Hundred Aspects of the Moon*
(Tsuki hyakushi, 1885 to 1892) and emails the owner only when a listing looks like a very good deal.

It runs as a Claude Code cloud scheduled task. A plain Java 21 toolkit does every deterministic step (fetching,
filtering, deduplication, FX, landed cost, decision rules, email rendering). Claude does the photo assessment and the
Gmail steps. All state is committed JSONL under `data/`. The full design is in [docs/SPEC.md](docs/SPEC.md) and the
exact run procedure is in [CLAUDE.md](CLAUDE.md).

## How a run decides to email you

1. `fetch` pulls every due source through the environment's allowlist (5 s between requests to one host).
2. `ingest` drops anything that is not a Moon series print in Java: wrong artist or series, noise words (books,
   posters, postcards, reproductions...), sold items and anything above CA$6,000. Relevance is judged on the listing
   title, so dealer biographies that mention the series do not count. Duplicates across sources are grouped by
   image dHash or matching title and price.
3. `prepare` pre-screens out listings whose landed cost is already above every recorded comp for that design, then
   writes at most 10 candidates per run (30 per day) with up to 6 photos, comps and the landed cost in CAD.
4. Claude assesses each candidate from its photos with the `assess-print` skill and writes `assessment.json`.
5. `decide` validates it against `schema/assessment.schema.json` and alerts only when one of these holds:
   - **Strong deal:** verdict `alert`, confidence not low, photos not insufficient, an original or later Meiji
     printing, and condition-adjusted fair value / landed cost of at least **1.3**.
   - **Owned design:** when every design in the listing is already in `reference/owned.csv`, the same rules apply
     but the ratio must reach **2.0** (`decision.owned-alert-ratio`), so a print you own only interrupts you when it
     is an exceptional deal.
   - **Price drop:** a watched listing whose new price lifts it over the bar that applies to it.
   - **Publisher marks:** the assessor reports whether the publisher's marks in the left margin are `present`,
     `framed` (a visible frame or mat covers the margin), `hidden` (the photos stop short of the margin) or `absent`
     (trimmed off or never printed). A listing with `absent` or `hidden` marks never alerts. A `framed` one can, with
     `[FRAMED]` in the subject and a warning to have the marks checked under the mat. Fair value is multiplied by
     `decision.publisher-margin-factors` (1.0 present, 0.7 framed, 0.7 hidden, 0.5 absent), which still applies to
     the newsletter's value factor.
   - **Trimmed:** each `trimmed` condition flag multiplies fair value by `decision.trimmed-factors` (0.6 at high or
     medium confidence, 0.8 at low), on top of the condition and publisher-margin factors. A trimmed print with no
     publisher marks ends up at 0.6 x 0.5 = 0.3 of its fair value, so it practically never alerts.
   - **Impression:** the assessor rates the impression `exceptional`, `strong`, `average`, `weak` or `unknown` from
     colour freshness, keyblock sharpness, bokashi and fading, comparing with a reference scan of the design. Fair
     value is multiplied by `decision.impression-factors` (1.2, 1.0, 0.8, 0.55 and 0.85), so a faded or late
     impression has to be much cheaper to alert. `exceptional` needs at least two of: very fine line detail, visible
     woodgrain, completely unfaded colours and full margins past the publisher's marks, and it only counts at high
     confidence; otherwise it is treated as `strong`. Assessments made before this field existed count as `strong`.

   Each alert attaches the listing's first photo at full size, shown inline in the email.

   - **Auction day bid guide:** some auction alert emails (Invaluable's) carry no usable price, so those lots can
     never clear the bar. When such a lot is assessed as a genuine Meiji copy (verdict not `pass`, confidence not
     low, photos not insufficient, publisher's marks `present` or `framed`, and no `trimmed` flag at medium or high confidence), the first run on its sale day, normally the 3:47am one, emails an
     `[AUCTION TODAY]` guide instead: the condition-adjusted fair value, the highest hammer price that would still be
     a 1.3 deal (2.0 for owned designs) and the hammer price that lands at fair value, after buyer's premium,
     shipping, duty and HST. The sale day comes from the date shown next to the lot in the email and is treated as
     ending at 23:59 US Eastern. Each lot gets one guide, recorded as `AUCTION_DAY` in `data/notifications.jsonl`.

Everything else is recorded as WATCHED or PASSED with no email. A weekly newsletter goes out on the first run
after Saturday 03:00, normally the 3:47am run (`digest` in `config/moonwatch.yaml`): the 5 open listings with the highest value factor
(condition-adjusted fair midpoint divided by landed cost), each with its photo, price, edition, condition and
summary. Ended auctions, expired listings and prints whose assessment flags them as trimmed are left out, and
designs you already own are marked. Any enabled source that has failed three or more runs in a row is listed at the end under
"Sources needing attention", with its last error and when it last worked.

## Sources

| Source | Code | How | Status |
| --- | --- | --- | --- |
| Egenolf Gallery | `egenolf` | Shopify `/products.json` | Live, fixture recorded |
| Mie Gallery | `mie` | Shopify `/products.json` | Live, fixture recorded |
| Ronin Gallery | `ronin` | SuiteCommerce `/api/items` JSON search, paged | Live, fixture recorded |
| Hara Shobo | `harashobo` | English keyword search + item pages | Live, fixture recorded |
| Arts and Designs of Japan | `artsanddesigns` | Yoshitoshi artist search + item pages | Live, fixture recorded |
| Richard Kruml | `kruml` | WordPress RSS feed | Live, fixture recorded |
| Scholten Japanese Art | `scholten` | Yoshitoshi inventory page | Live, fixture recorded |
| Shukado | `shukado` | Yoshitoshi artist page + item pages (Shift_JIS) | Live, fixture recorded |
| eBay | `ebay` | Browse API `item_summary/search`, then `item/{id}` for each prepared candidate | Live with `EBAY_CLIENT_ID` / `EBAY_CLIENT_SECRET` |
| eBay, LiveAuctioneers, Invaluable saved searches | `*-alerts` | Gmail label `moonwatch/alerts`, parsed in Java (click-tracking links are decoded, LiveAuctioneers thumbnails are swapped for the full image), Claude extracts unknown formats | Built, waits for the Gmail labels and saved searches |
| Waddington's | `waddingtons` | | Disabled: `bid.waddingtons.ca` blocks automated requests (CloudFront 403); covered by auction-platform alerts |
| Zacke | `zacke` | | Disabled: Cloudflare challenge (HTTP 403); reach it through LiveAuctioneers/Invaluable alerts |
| Yahoo Auctions Japan via Buyee | `buyee` | | Disabled: HTTP 403 to automated requests, not bypassed by design |
| Yahoo Auctions Japan via Buyee saved-search emails | `buyee-alerts` | Gmail label `moonwatch/alerts`, parsed in Java | Live. One photo per lot, the full-size original on `auctions.c.yimg.jp`; the end time is approximate because the email only says how many days or hours are left. Landed cost adds estimated Buyee fees (`buyers-premium-pct` 4 and `fixed-fees` ¥1,500 in `config/sources.yaml`) |

eBay details: with `ship-to-country: "CA"` (and optionally `ship-to-postal`) in its settings, the search keeps only
items that ship to Canada and returns the seller's real shipping quote and item country, which the landed cost uses
in place of the country table. Before a candidate folder is written, `prepare` fetches the full item: condition,
item specifics, return policy and the description go into `context.md` (never `data/`, and no seller details are
kept anywhere). An item whose seller declares a reproduction in its item specifics, for example
`Original/Reproduction: Antique Reproduction`, is marked PASSED without using an assessment slot.

Any other Shopify dealer can be added with a few lines in `config/sources.yaml` (`adapter: shopify`), and any
WordPress dealer with `adapter: rss`.

## Reference data

- `reference/designs.csv`: all 100 designs with English, romaji and Japanese titles from Wikipedia, plus dealer
  titles harvested from Egenolf's sold inventory as aliases. 71 Stevenson numbers come from the Wikimedia Commons
  file numbering (`number_source: commons`), which matches dealer numbering where checked (Gojo Bridge #61, Pleasure
  Quarters #24, Huai River #48, Cloth-beating #84). The other 29 are inferred by order (`number_source: inferred`)
  and should be checked. `premium_tier` is blank (treated as 2) until you fill it in.
- `reference/comps.csv`: seeded with 173 sold prices from Egenolf and Ronin (dealer retail, so above auction hammer
  prices) covering 64 designs, plus a Mie Gallery sold price and 15 dealer asking prices for designs that had no
  sold price. Asking rows (venue `(dealer, asking)`) are what a dealer listed an untrimmed original copy at, taken
  from moonwatch's own listings and assessments, so they are an upper bound rather than a sale. A listing is never
  shown its own price as a comp. A further 80 Egenolf sold prices come from its whole store history, each checked by
  eye against the reference scan; their `sale_date` is the date Egenolf listed the print, and 2019-07-27 is when its
  store moved to Shopify, so those sales may be older. 95 designs now have comps. `prepare` writes each matched design's comp count,
  median, mean and range in CAD into the candidate's context, plus an anchor that blends the design's median with
  the series baseline (the median of every design's median) as if the baseline were two more comps, so a design
  resting on one or two dealer sales is not valued from a single outstanding copy. Add auction results as you have them.
- `data/observed-comps.csv` (written by `mw finish`): prices moonwatch has seen on its own assessed listings, as a
  second comp source that grows over time. Only single-design lots with an original or later Meiji edition, medium or
  high confidence and usable photos count. Each price is divided by the toolkit's quality factor (condition,
  impression, publisher margin, trimming, from `decision` in `config/moonwatch.yaml`) to estimate the price of a very
  good, strong, untrimmed copy; copies whose factor is below `comps.min-quality-factor` (0.5) are too far from that
  to normalize and are left out. Each row has a kind:

  | kind | meaning | weight |
  |---|---|---|
  | `dealer_sold` | a dealer marked it sold or on hold | 0.75 |
  | `dealer_delisted` | the listing disappeared, sold or withdrawn | 0.5 |
  | `auction_last_bid` | the last bid seen before an auction ended, only when bidding was seen | 0.75 |
  | `live_ask` | still offered | caps only, at the second-lowest |

  The anchor's median counts observed prices at their weight next to the curated comps (weight 1), and the anchor
  never exceeds the second-lowest normalized live ask, since a comparable copy can be bought for that. The
  second-lowest rather than the lowest means one generously assessed cheap copy cannot drag a design down, and a design
  with a single live ask is not capped. Weights are set in
  `comps.observed-weights`. `reference/comps.csv` stays yours to curate and the toolkit never writes it.
- `reference/images/NN.jpg`: public-domain scans from Wikimedia Commons, one per design, listed with file page,
  download URL and licence in `reference/images/SOURCES.csv`. All 100 are present.
  Wikimedia rate-limits the cloud environment, so they were fetched from another machine with
  `python scripts/fetch_reference_images.py` (needs Pillow; it only downloads missing files). `prepare` copies the
  scans of the matched designs into each
  candidate folder as `reference-NN.jpg`, and the assessor uses them to confirm the design and judge colour loss.
- `reference/images/sheets/NN.jpg`: full-sheet photos from Egenolf Gallery's sold inventory for 86 designs, each
  checked by eye against the Commons scan, with the page and image URL in `sheets/SOURCES.csv`. Egenolf has no sold
  copy under a recognisable title for #1, 5, 37, 43, 48, 54, 62, 71, 84, 87, 88, 93, 94 and 99. To restore a
  missing file, run `python scripts/fetch_egenolf_references.py`, which downloads only the rows in SOURCES.csv. The
  Commons scans are cropped at the border, so these are what the assessor compares margins, proportions and the
  publisher's block against when judging trimming. When a listing is assessed again, `context.md` shows the earlier
  trimmed verdict and the assessor keeps it unless the photos are new or it can name evidence that was missed, since the
  flag used to flip between assessments of the same photos. `prepare` copies them as `reference-NN-sheet.jpg`. They show
  outstanding copies, so the assessor treats them as a best case for impression. They are Egenolf's photographs:
  keep them as internal references, never in emails.
- `reference/owned.csv`: your collection, one row per print by Stevenson number. It sets which listings need the higher owned-design bar.
- `reference/edition-notes.md`, `reference/buying-rules.md`: templates for you to fill in.

Run `java -jar target/moonwatch.jar check-reference` after editing a CSV.

## Commands

```bash
./mvnw -q -B package -DskipTests
```

```bash
java -jar target/moonwatch.jar preflight
```

Other commands: `fetch [--force] [--source <code>]`, `ingest [--extracted]`, `prepare`, `decide`, `feedback`,
`digest [--force]`, `reassess --listing <id>` (queue an open listing to be assessed again on the next run), `mark-sent --file <n>.json --message-id <id> --thread-id <id>`, `finish [--error <msg>]`,
`check-reference`.

## Tests

```bash
./mvnw verify
```

The suite runs offline against fixtures recorded from the real sites (see `src/test/resources/fixtures/README.md`).

## First dry run (2026-12-13)

A full live run in a scratch workspace (nothing committed to `data/`): 948 listings fetched from eight sources,
898 dropped as not Moon series, 2 filtered (one over the price ceiling, one catalogue), 48 candidates, 4 removed by
the comp pre-screen, 10 assessed from their photos (the per-run cap), 34 waiting for later runs. Result: 0 alerts,
8 watched, 2 passed. The closest was Arts and Designs of Japan's Huai River Moon at US$350 with a deal ratio of 1.27,
just under the 1.3 alert bar.
