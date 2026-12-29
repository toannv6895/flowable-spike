# Lane D — Layout / Style / Rotation / Font (MISSING inventory, 2026-12-29)

Branch `report-missing-layout-20261229` from paired `06811357`.

## Adopt vs build (reference-first)

References checked: JasperReports 7.1.1 API/jar on EC2
(`JasperDesign.setColumnCount/setPrintOrder/setTitleNewPage`,
`RotationEnum`, `SimpleFontFamily`), JasperReports JRReport
docs (columnCount/printOrder/titleNewPage semantics, text
rotation None/Left/Right/UpsideDown), Bold Reports tenant
custom styles + custom fonts (tenant upload, designer
dropdown, server must supply the font stream for PDF embed —
browser `@font-face` alone does not embed), ActiveReportsJS
font configuration (per-face font files registered with the
designer/viewer).

| Capability | Adopt | Build (own) | Why |
|---|---|---|---|
| columnCount / columnSpacing / printOrder / titleNewPage | JasperReports native report attributes | Authored schema + validator bounds + designer controls | Engine already fills columns; rebuilding pagination would fork Gate behaviour |
| Rotation 90/270 | Native `RotationEnum` (RIGHT/LEFT) on text/image | Authored `rotationDeg`, geometry swap for graphic elements | Closed enum is the print truth |
| Rotation -45 | — (no native arbitrary angle) | Rasterise same frame at 3x (`ReportRotatedText`), compiler-generated expression only, whitelisted | Canvas/Pageless CSS rotate must match PDF; dynamic FIELD values rasterise at fill time |
| Shared style cross-report | Bold tenant custom-style pattern; SPI-registry governance pattern in-repo | Tenant-scoped immutable versions, `sharedRef {key,version}` pin, fail-closed materialise before validate/render, JDBC V83 | No Jasper/Bold code adoptable (license/stack); pattern only |
| Tenant font upload | JasperReports font extension (`SimpleFontFamily`, pdfEmbedded Identity-H) | Upload gate (magic/size/AWT parse/Vietnamese glyph audit), `tenant:<key>@v<n>` refs, per-render context registration, JDBC V83 | Font must embed in PDF and never leak across tenants |

Rejected: global font registration (cross-tenant leak),
free-form family names (silent fallback, RG-FNT-001),
WOFF/WOFF2/TTC upload (web/collection formats, fail-closed),
arbitrary rotation angles beyond {0,90,270,-45} (inventory
scope; native enum + one raster angle).

## Semantics / declared limits

- Multi-column: DETAIL/GROUP bands repeat per column;
  TITLE/PAGE_HEADER/PAGE_FOOTER/SUMMARY span printable width.
  Detail/group elements wider than one column are refused by
  the validator. Column width floor 20mm, 1–8 columns,
  spacing 0–20mm.
- Rotation frame is the print frame: 90/270 text rotates
  inside the authored frame (author a tall frame for vertical
  text); canvas/Pageless rotate the whole box as a visual
  approximation. -45 raster matches canvas exactly; raster
  text is not selectable/searchable in PDF and uses the
  bundled fallback family if the style names a tenant font.
- Shared style: publishing creates a new immutable version;
  reports pin key+version. Inline props override shared
  props. GLOBAL scope is admin-only; a tenant writes only its
  own scope. Materialisation refuses missing/cross-tenant
  refs — never unstyled fallback.
- Tenant font: TTF/OTF only, ≤2MB, full Vietnamese + basic
  Latin glyph audit at upload (refused otherwise, with the
  missing-glyph list). Family name read from the font.
  Definitions reference `tenant:<key>@v<n>`; authored internal
  names (`TenantFont-…`) are rejected by the validator.
  Fonts register only on the render's JasperReportsContext.
  Canvas/Pageless show the bundled stack until a tenant
  `@font-face` endpoint ships (declared fallback); PDF embeds
  the real font. JRXML references the internal name and
  declares the font file as a loss; shared styles materialise
  inline in JRXML with the authored ref kept in the embedded
  canonical definition.
- Migration V83: if another MISSING lane claims V83, the
  integrator renumbers; table names are lane-D specific.
- Subreport child definitions: shared styles/fonts in a child
  resolve through the same tenant when the child renders via
  the service paths above; a child compiled only as a
  subreport inside a parent render keeps bundled-font
  fallback for tenant refs (declared, follow-up if needed).
