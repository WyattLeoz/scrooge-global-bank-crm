# Bundled font: DejaVu Sans

`DejaVuSans.ttf` is the regular face of DejaVu Sans 2.37, used by the PDF export
(`OpenHtmlToPdfMeetingBriefExportAdapter`). The licence is `DejaVu-LICENSE.txt`
and must stay next to the font: it permits embedding and redistribution as long
as the copyright notices travel with it.

| | |
| --- | --- |
| Source | https://github.com/dejavu-fonts/dejavu-fonts/releases/download/version_2_37/dejavu-sans-ttf-2.37.zip (417,746 bytes), `ttf/DejaVuSans.ttf` |
| Size | 757,076 bytes (the size published for 2.37) |
| SHA-256 of the font | `7da195a74c55bef988d0d48f9508bd5d849425c1770dba5d7bfc6ce9ed848954` |
| SHA-256 of the zip | `5c6e497a2f36552cb5ffb112c413a6af39c0f3c47653662b90b4fa6499822fd7` |

Upstream publishes no checksum, so these hashes are the ones computed when the file
was added. They let a later change to the file be noticed; they do not prove it
matches an upstream value.

## Why it is here (AGENTS.md rule 4: say why an existing option will not do)

The PDF engine's built-in fonts only cover the Windows-1252 character set. Anything
outside it, such as an arrow, is replaced by `#` - which would silently change the
text of a brief the Agent approved. DejaVu Sans covers arrows and most symbols. It is
a resource, not a Maven dependency, and only the glyphs a document uses are embedded in
each PDF.

## Limits

- Only the regular weight is bundled, so headings are not bold in the PDF.
- Characters DejaVu does not have (CJK, emoji) still print as `#`.
