# tML Pocket Launcher 官网

站点使用 GitHub Pages 托管。将 `website/` 或 `scripts/website/` 的改动推送到 `main`，GitHub Actions 会构建并部署官网。

- 发布 APK 时，在 GitHub Releases 填写标题和发行说明，然后上传 `.apk` 附件并发布。官网自动列出发行记录并链接至完整说明。有正式版 APK 时优先展示最近发布的正式版，否则展示最近发布的预览版。
- 双语发行说明使用 `## 简体中文` 和 `## English` 两个标题，各语言下用三级标题和项目列表组织正文，标题与列表之间留一个空行。官网及启动器首页公告会从同一条 Release 读取对应语言的内容。
- 在 `announcements.json` 的 `zh-CN` 和 `en` 列表中编辑开发公告。部署时，构建脚本会合并公开发行记录，同时生成官网页面和启动器使用的 `news-zh-CN.json`、`news-en.json`。两端的公告日期、顺序、正文和链接共用同一份数据。若在发版后单独增删附件，可从 Actions 手动运行 **Deploy launcher website** 刷新下载入口。

可在仓库根目录使用 Node.js 和 GitHub CLI 构建含公告的完整预览：

```powershell
gh api --paginate --slurp 'repos/FireworkSky/tML-Pocket-Launcher/releases?per_page=100' | Set-Content -Encoding utf8 "$env:TEMP/tml-launcher-releases.json"
node scripts/website/build.mjs "$env:TEMP/tml-launcher-site" "$env:TEMP/tml-launcher-releases.json"
```

The build renders the homepage from the shared template and the English and Simplified Chinese catalogs in website/i18n. Open index.html for English or zh-CN.html for Chinese. The en.html alias remains available. The root URL honors an explicit saved language choice.
