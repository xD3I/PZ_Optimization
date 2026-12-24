# Launcher language

The launcher uses Simplified Chinese for `zh`, `zh-CN`, `zh-SG` and `zh-Hans` display locales. Other locales use English. Pass `--lang zh-CN` or `--lang en` to override the choice for one run. For example, on Windows run `PZ-Optimization-Launcher.exe --lang zh-CN`.

The regular typeface still draws the Latin text. Chinese glyphs are rasterised on demand from an installed font such as Microsoft YaHei UI, PingFang SC or Noto Sans CJK SC. If no usable font is available the launcher logs a warning and uses English. There is no font download or Workshop dependency.

In **Mod configuration**, type or paste a Chinese phrase such as `血脚印`, a mixture such as `GPU 草地`, an English name or a setting key. Results come from the installed menu’s search index. Its page-level switches are still on their respective tabs. Names entered by the player, mod descriptions, diagnostic output and the report template retain their original text. **Versions** offers Chinese summaries for known releases and a link to the original English notes. A change to the published notes makes the launcher show the new original.

## Maintaining the catalogues

`resources/i18n` contains UTF-8 files with one source and one translation per line, separated by a single tab. Use `\n` for an embedded newline and `\s` for a trailing space. Leave numbered placeholders such as `{0}` intact when moving arguments. Missing translations fall back to their source.

- `zh-CN.tsv` contains launcher UI and message templates used by `tr`.
- `menu-zh-CN.tsv`, `tips-zh-CN.tsv`, `effects-zh-CN.tsv` and `choices-zh-CN.tsv` match the text returned by the installed menu. Prefix an ambiguous source with `settingKey|` to scope it. Translate the display text only. The menu supplies the keys, defaults, values and actions.
- `aliases-zh-CN.tsv` maps an English setting label to space-separated search terms. English search still runs in the installed menu.
- `releases-zh-CN.tsv` maps `tag|sha256` to a Chinese summary. The digest is SHA-256 of the UTF-8 `Release.notes` after `Model.parseReleases` strips carriage returns, the build header and surrounding whitespace.

`launcher/test.sh` checks locale selection, catalogue structure, formatting, game text fallback and input. With an installed menu it also checks that a translated search result keeps the setting’s key. The other suites run in English.
