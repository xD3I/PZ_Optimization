# Launcher language

The launcher uses Simplified Chinese for `zh`, `zh-CN`, `zh-SG` and `zh-Hans` display locales. Other locales use English. Pass `--lang zh-CN` or `--lang en` to override the choice for one run. For example, on Windows run `PZ-Optimization-Launcher.exe --lang zh-CN`.

The regular typeface still draws the Latin text. Chinese glyphs are rasterised on demand from an installed font such as Microsoft YaHei UI, PingFang SC or Noto Sans CJK SC. If no usable font is available the launcher logs a warning and uses English. There is no font download or Workshop dependency.

In **Mod configuration**, type or paste a Chinese phrase such as `血脚印`, a mixture such as `GPU 草地`, an English name or a setting key. Results come from the installed menu’s search index. Its page-level switches are still on their respective tabs. Setting keys, stored values and names entered by the player stay unchanged.

**Mods** uses the selected build's Simplified Chinese name and description. Missing fields fall back to the mod's `common` folder and then to `mod.info`. Searches also match the original name and ID. **Saves** shows translated mode names while keeping directory and backup names intact. **Report issue** previews the template in Chinese and can show the original. Copying the template and opening the GitHub form keep the English fields for maintainers.

**Versions** offers Chinese summaries for 57 releases in the December 24, 2026 snapshot. Select **英文原文** to read the original notes. A new release or a change to published notes makes the launcher show the original text until a matching summary is added.

## Maintaining the catalogues

`resources/i18n` contains UTF-8 files with one source and one translation per line, separated by a single tab. Use `\n` for an embedded newline and `\s` for a trailing space. Leave numbered placeholders such as `{0}` intact when moving arguments. Missing translations fall back to their source.

- `zh-CN.tsv` contains launcher UI and message templates used by `tr`.
- `installer|` keys in `zh-CN.tsv` match full lines from the bundled installation scripts. Number the source placeholders in capture order and put more specific patterns first. Unknown diagnostics, paths and commands retain their original text.
- `menu-zh-CN.tsv`, `tips-zh-CN.tsv`, `effects-zh-CN.tsv` and `choices-zh-CN.tsv` match the text returned by the installed menu. Prefix an ambiguous source with `settingKey|` to scope it. Translate the display text only. The menu supplies the keys, defaults, values and actions.
- `aliases-zh-CN.tsv` maps an English setting label to space-separated search terms. English search still runs in the installed menu.
- `releases-zh-CN.tsv` maps `tag|sha256` to a Chinese summary. The digest is SHA-256 of the UTF-8 `Release.notes` after `Model.parseReleases` strips carriage returns, the build header and surrounding whitespace.

`launcher/test.sh` checks locale selection, catalogue structure, formatting, game text fallback, input, dynamic menu messages, save display, mod metadata, report previews and installer output. With an installed menu it also checks that a translated search result keeps the setting’s key. The other suites run in English.
