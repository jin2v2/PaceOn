# Home design assets

Source: https://www.figma.com/design/VBrVnoaL7Ib0dljp7wloZh/Pace-On?node-id=2366-13286

Downloaded 2026-09-14 from the exact asset URLs returned by Figma design context.
PNG/SVG bytes are preserved; the app never depends on the expiring download URLs.

| Asset | Figma source / geometry |
| --- | --- |
| logo.png | 2263:14586, original source fill; 123×25 crop with original transform retained in HomeLogo |
| coach.png | 2263:14621, original purple rabbit; 56×56 in coach card, 172×172 in guide, 80×80 loading; contain, no recoloring |
| watch.svg / settings.svg | 2286:15229 / 2263:14571; 16×16 / 30×30, touch targets at least 48dp |
| arrow.svg / chevron.svg / check.svg | 2216:107 / 2263:14625 / 2220:149; 24×24 / 16×16 / 16×16 |
| home.svg / run.svg / pet.svg / records.svg | 2232:14034 / 2232:14038 / 2232:14042 / 2232:14046; exported inner glyph bounds positioned within original 24×24 container in HomeAssetIcon |
| coach_bubble.svg | 2308:13291; export 362×252 including outline and shadow bounds, uniformly scaled; text scrolls within bubble when needed |

Flutter SVG does not render the bubble's SVG filter shadow; the original pixel
outline is rendered. The source filter is kept in the asset for future renderers.

Pretendard: existing project font. Barlow Condensed SemiBold: Google Fonts
`ofl/barlowcondensed/BarlowCondensed-SemiBold.ttf`, SIL Open Font License 1.1.
System status bar and gesture area are native system UI, not Figma raster assets.

## Navigation update (2026-09-15)

`ranking.svg` and `my_page.svg` are locally authored 24×24 vector icons for the
new ranking and profile destinations. They use the existing navigation color
and stroke style; they are not exports from the original Figma wireframe.
The main navigation now uses `home.svg`, `ranking.svg`, and `my_page.svg`.
# First-start reference (2026-09-15)

- `onboarding_momo.svg`: Figma file `XnA3ZCwJeFMD4xOPsVdems`, welcome frame `673:4792`, MCP asset `ae1001fc-6e82-4c20-9983-3763f4d97518.svg`. Original SVG preserved. `OnboardingMascot` retains nested frame insets for the 188/120dp containers.
# Samsung Health connection icon

`samsung_health.jpeg`: embedded original image from page 19 of the user-provided `260901(화)_코치세션_Samsung_Health_Data_SDK_사용법_양다인.pdf` (xref 748). Extracted without alteration; Samsung Health One UI 8.5 icon shown beside its official name, used only for the connection screen.
