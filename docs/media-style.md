# Media style

The look of every image, animation and window PZ Optimization publishes: the README and Workshop cards since
2026-10-06 (`harness/efficiency-anim.py` is the reference implementation), the desktop launcher (`launcher/`) and, since 2026-12-20, the
in-game performance overlay (`src/pzopt/pzopt/ProfPanel.java`: black blocks over the game instead of a surface).
One face, one strip, no hues: the game's own picture is the only colour on a card.

## The card

A square canvas, 630 x 630 (the Workshop description column is 655 px wide, so cards are drawn at the size they show).
Two zones:

- **The strip**, flush left, the full height: 80 px wide at 630 (`round(80 * size / 630)`, made even). It holds one
  label, the card's subject in mixed case (`PZ_Optimization`, `Optimizations`, `Enhancements`, `Fast Boot & Load`,
  `Handheld Efficiency`, `2 Minute Install`, `6x Vs Other Mods`), 42 px at 630, rotated so it **reads top to bottom**
  (the text turned -90 degrees: the first letter at the top, the letters' feet towards the scene). The label's ink is
  centred across the strip and starts at the scene's padding from the top (26 px at 1.0, 20 px at 630). Nothing else
  goes in the strip on a card; an application may put its links at the strip's foot (below).
- **The scene**, the rest of the width: a game capture (comparison and install animations) or the surface colour
  (tables, lists). Everything else on the card is drawn in the scene.

The theme is `light` (black strip, white label) everywhere; `dark` (a white strip with surface-coloured text) exists
in `THEMES` and is unused.

## Colour

Monochrome. White means ours / enhanced, grey means stock; there is no green, amber or red. Values are 8-bit sRGB.

| Role | RGB | Use |
|---|---|---|
| strip | 0, 0, 0 | the strip |
| strip text | 255, 255, 255 | the strip label |
| surface | 11, 11, 14 | the scene of a table or list card (the launcher's surfaces are pure black since 2026-12-23) |
| raised | 24, 24, 28 | a highlighted row (ours in the mods table), a hovered control |
| raised high | 34, 34, 39 | a selected segment, a progress fill, a tooltip |
| AFTER | 240, 240, 244 | ours / enhanced numbers, names, the big status words |
| BEFORE | 150, 150, 156 | stock numbers and their units |
| CAPTION | 190, 190, 196 | column heads, side captions (STOCK / ENHANCED), the caption line over a heading |
| dim | 120, 120, 126 | descriptions under a name, footers, timestamps |
| rule | 60, 60, 66 | the line under a column head |
| row line | 32, 32, 37 | the line between rows |
| foot rule | 40, 40, 46 | the line above a footer |
| divider | 255, 255, 255 | the stock / enhanced divider over a capture |

Over a capture, text sits on a black bottom gradient: alpha rising with `t^1.6` to 200 over the bottom 42 % of the scene
behind number blocks, to 170 over the bottom 25 % behind plain side labels.

## Type

**Martian Mono, semi-wide regular** (`MartianMono-sWdRg.ttf`, Evil Martians, OFL; installed at
`~/.local/share/fonts/specimens/`, shipped with the launcher in `launcher/resources/fonts/`) is the only face, at the
one weight. Hierarchy comes from size and the colour roles, never from bold or italics.

- Captions and column heads are upper case (`STOCK`, `ENHANCED`, `OPTIMIZATION`, `OURS`); names and labels are
  mixed case; descriptions are lower case sentences without a closing full stop.
- A number carries its unit in a smaller size on the same baseline, one space or 8 px apart (`512` + ` fps`).
- The comparison captions are always **STOCK** and **ENHANCED**, never "before / after" or "vanilla".
- Units as the docs write them: fps, ms, s, W, mJ/frame, px; `p99 5.8 ms` as a secondary line.

Sizes at 630 (the k = 0.75 scale of the animation code, `round(px * k)`):

| Element | px |
|---|---|
| strip label | 42 |
| big number (fps) / its unit | 48 / 24 |
| secondary line (p99, watts) / its unit | 25.5 / 13.5 |
| side caption over a number block | 11.25 |
| side label of a visual comparison | 30 |
| table / list: caption, name, value, description, footer | 10.5, 12.5, 13, 9.2, 9.2 |

## Layout

- Padding 26 px at 1.0 (20 at 630) from every scene edge; the strip label starts at the same distance from the top.
- **Comparison** (`efficiency-anim.py VIDEOS`): one view of the scene, stock left of the divider, enhanced right of it.
  The stock block sits bottom left (grey), the enhanced block bottom right (white): caption, big number, secondary line,
  baselines stacked from the bottom up. Each block is wiped with its own picture as the divider passes.
- **Three panes** (`TRIPLES`, vs other mods): stock | the other mod | ours, a number block centred in each third.
- **Race** (`RACES`): stock | ours in two fixed halves with a white separator, a live clock or fps counter per side,
  optionally a black end card with each side's result and the ratio.
- **Table / list** (`feature-list-card.py`, `mods-table-card.py`): a caption line (wrapped), a head row (name column left,
  STOCK and OURS right-aligned, the OURS column on the right edge, STOCK 92 px left of it at 630) with the rule under it,
  rows of equal height (name in AFTER, one description line in dim, stock in BEFORE, ours in AFTER), row lines between
  rows, the foot rule and the footer (the machine and the runs behind the numbers) at the bottom.
- **Install walkthrough** (`install-anim.py`): where the numbers go, `n.` in grey, the step's big word, two or three
  detail lines; every step full size; no step counter, no divider.
- Square corners everywhere. No shadows, no outlines round panes, no icons on cards.

## Motion

- The divider: hold on enhanced 1.2 s, cosine-eased sweep to stock 2.0 s, hold 1.2 s, sweep back 2.0 s, hold on
  enhanced 1.5 s (`END_HOLD`): one 7.9 s loop. The line is 2 px white with a soft 6 px shadow and fades out over the last
  12 % of the width at each edge (`LINE_FADE`).
- Three panes: both dividers sweep out to thirds together, hold 2.6 s (`THIRDS_HOLD`), sweep back.
- Counters count up over ~1 s with an ease-out; clocks run in real time and freeze when their side finishes.
- An application animates the same way: eased (exponential approach or cubic ease-out), 60-250 ms for hovers and
  toggles, nothing that loops while idle.

## Applications (the launcher)

The launcher (`launcher/src/pzopt/launcher/Screen.kt`, `Ui.kt`) is a card that grew controls; the sizes are the card's
x 4/3 in logical pixels.

- The strip: 108 px, label 56 px (44 when it would reach the links), reading top to bottom. Its foot holds the link
  icons (GitHub, Discord, Steam Workshop; Simple Icons marks, 24 px in 52 px squares with a row-line ring), with a
  tooltip to the right of the strip on hover.
- Every surface is black (#000), dialogs and lists too; hairlines part the zones and a lighter fill only marks what is chosen or pointed at.
- The main section: a navigation sidebar on its left (the games, then the page's sections), then a caption line, a two-tone big line (the build in BEFORE, the state word in
  AFTER), the last played character with the map and the skills, tables in the list-card layout, button rows under caption heads, an activity log.
- A sidebar on the right behind a row line: settings under caption heads, the primary action at its foot.
- Controls: square buttons with a rule-coloured hairline ring (CAPTION on hover); the primary button is an AFTER block
  with near-black text (and, when launching through Steam, the Steam mark beside it); a switch (OFF | ON) and every
  choice of a few is one segmented box: a CAPTION-coloured hairline ring and dividers, capitals, the chosen part
  raised with AFTER text, the others in DIM; the raised part slides.

## Encoding

- **Cards** (animations): animated AVIF, 60 fps, libsvtav1 CRF 35 preset 4, 10-bit 4:2:0 BT.709 tags
  (`harness/anim-encode.py`), ~0.5-1 MB at 630. Captures are HDR, so their frames are tone-mapped first:
  `zscale=tin=smpte2084:pin=bt2020:min=bt2020nc:t=linear:npl=200,tonemap=hable,zscale=p=bt709:t=bt709:m=bt709`.
  Review copies and the Steam preview are GIFs (gifski); still cards are PNG.
- **Videos** under `docs/media/` stay AV1 10-bit HDR (PQ / BT.2020, `av1_nvenc`, `setparams` + `write_colr` tags), like
  the gpu-screen-recorder captures; SDR sources are mapped to PQ (reference white 203 nits); never tone-map a published
  video to SDR H.264. Text drawn into an HDR video uses the colour roles above mapped to PQ.
- Render through the queue: `harness/queue.sh submit media --out <file> -- python3 harness/efficiency-anim.py ...`.
  A `--still png` layout check needs no queue.

## Scripts that implement it

| Script | Output |
|---|---|
| `harness/efficiency-anim.py` | the comparison, three-pane and race animations; `chrome()`, `THEMES`, the colour constants and the divider timing every other card imports |
| `harness/feature-list-card.py` | the Optimizations and Enhancements list cards (`77-optimizations-list.png`, `79-enhancements-list.png`) |
| `harness/mods-table-card.py` | the vs-other-mods table (`70-vs-other-mods-table.png`) |
| `harness/install-anim.py` | the install walkthroughs (`72-install-script.avif`, `73-install-manual.avif`), the helper window's frames, the Mods list posters |
| `harness/anim-encode.py` | AVIF / GIF / WebP encodes of composited frames, scored against the source |
| `launcher/` | the desktop launcher in the same template |

Older media (`harness/newcard.py` and the "New!" GIF cards built on it, `stitch-showcase.py`'s results card,
`mods-table.py`, `updater-card.py`, `readme-chart.py`) use the previous look: Noto Sans / Noto Sans Mono, green for ours,
amber for stock. Do not copy them; redraw a card in this template when it is next regenerated.
