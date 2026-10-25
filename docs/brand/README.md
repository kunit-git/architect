# Architect visual identity

Architect is a portable UML modeling application for people and AI agents, with
structured models designed for Git. The mark constructs an **A** from a pair of
drafting compasses and a ruler: tools for turning an idea into a precise plan. The
compass has a grip, a circular hinge, a needle and a pencil leg; a teal ruler with
measurement graduations forms the crossbar. The wordmark uses original
geometric lettering, exported as outlines with no font dependency.

![Logo, dark variant, and application icon sizes](preview.png)

## Assets

All production assets are in
[`architect-desktop/src/main/resources/dev/architect/desktop/brand`](../../architect-desktop/src/main/resources/dev/architect/desktop/brand/).

| Asset | Use |
| --- | --- |
| `architect-logo.svg` | Horizontal logo on light backgrounds; scalable, transparent |
| `architect-logo-light.svg` | Horizontal logo on dark backgrounds |
| `architect-logo.png`, `architect-logo@2x.png` | Transparent 680 × 160 and 1360 × 320 raster logos |
| `architect-logo-light.png`, `architect-logo-light@2x.png` | Matching dark-background raster logos |
| `architect-icon.svg` | Scalable application icon with a rounded navy tile |
| `architect-icon-{size}.png` | Transparent square icons at 16, 24, 32, 48, 64, 128, 256, 512 and 1024 pixels |
| `architect-mark.svg` | Single-color symbol without a tile; change the fill for monochrome use |

The desktop loads the PNGs directly from the JAR. Window managers select from the
available icon resolutions; systems supporting Java's taskbar icon API also receive
the icon (including the macOS Dock). The welcome screen selects the appropriate logo
for its background and renders it at 340 × 80 logical pixels. Headless CLI commands
do not load the branding or desktop toolkit.

## Colors and spacing

| Color | Hex | Role |
| --- | --- | --- |
| Navy | `#142D42` | Icon tile and primary lettering |
| Teal | `#43D9C3` | Compass grip and ruler |
| Ice | `#F4FAFC` | Compass legs, hinge and reversed lettering |

Keep at least one hinge diameter of space around the standalone symbol, or one
capital-letter stroke width around the horizontal logo. Keep the icon square and
the logo at its 17:4 aspect ratio. Use the icon alone below a 200-pixel logo width.
Do not add shadows or gradients, stretch the artwork, or reposition the tools.
Use the monochrome mark when color reproduction is unavailable.

## Regenerate

From the repository root with the project's JDK:

```sh
java -Djava.awt.headless=true scripts/GenerateBrandAssets.java
```

The development-only generator is the editable artwork source. It writes all SVG
and PNG variants and the preview above from shared vector geometry. PNG exports use
supersampling for small sizes. It needs no external packages, font files, or network
access and is not included in the application JAR.
