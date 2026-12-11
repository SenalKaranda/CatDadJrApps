# Art provenance log

One row per bundled art asset: coloring pages, stamps, templates, backgrounds and sounds-as-art. An asset
with no complete row doesn't ship. Candidate sources and their rules are in [art-sources.md](art-sources.md).

**Required fields:**

| Field | Meaning |
|---|---|
| asset_id | Stable id + in-app path |
| title | Human-readable name |
| source | Source name, item URL, author/creator |
| licence | SPDX id + licence URL |
| credit_line | Exactly as shown in the in-app licences screen ("—" for CC0 with no courtesy credit) |
| retrieved | Date retrieved |
| original_sha256 | SHA-256 of the original file + where the original is archived |
| archive_url | Wayback/archive URL of the item page |
| original_format | Format and size |
| modifications | Recoloured, simplified, gaps closed, etc. |
| derivative_licence | Only if share-alike applies |
| ai_generated | stated / suspected / no |
| trademark_check | pass / fail (no licensed characters, logos, or studio mascot) |
| kid_review | Reviewer + date |
| notes | Red flags (`pd_issue`, uploader doubts, …) |

## Log

| asset_id | title | source | licence | credit_line | retrieved | original_sha256 | archive_url | original_format | modifications | derivative_licence | ai_generated | trademark_check | kid_review | notes |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
