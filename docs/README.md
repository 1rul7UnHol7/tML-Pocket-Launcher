# 项目文档

## 使用启动器

| 文档                            | 内容                                     |
| ------------------------------- | ---------------------------------------- |
| [安装使用](getting-started.md)  | 设备要求、资源来源、版本安装、触控、备份 |
| [Terraria PE 支持](terraria-pe.md) | 支持条件、资源转换、启动和常见问题 |
| [功能状态](android-launcher.md) | Android 已实现功能、限制、验证范围       |
| [故障排查](troubleshooting.md)  | 导入、下载、构建及启动问题               |

## 开发与贡献

| 文档                                    | 内容                                     |
| --------------------------------------- | ---------------------------------------- |
| [开发指南](development.md)              | 环境、编译参考、构建、测试和真机调试     |
| [架构](architecture.md)                 | 源码分层、进程、桥接、安装事务和用户数据 |
| [代码规范](code-style.md)               | 命名、文件布局、依赖边界与检查要求       |
| [UI 框架](ui-framework.md)              | Compose、Rust 界面、操作分发与验证           |
| [贡献说明](../CONTRIBUTING.md)          | 提交与问题反馈                           |
| [安全报告](../SECURITY.md)              | 漏洞报告与日志脱敏                       |
| [第三方声明](../THIRD_PARTY_NOTICES.md) | 依赖、来源及授权                         |

## 设计与历史

- [Deck Pocket 登录与 Bionic ARM64 启动方案](steam-deck-pocket.zh-CN.md) 说明 ARM64 构建、Steam 登录、游戏交接和内存验收流程。

[`branding/tml-pocket-launcher`](branding/tml-pocket-launcher) 保存图标提案、当前试装素材与可重现导出脚本说明。`superpowers/` 保存实现设计和验证记录，属于历史上下文；当前行为以源码、上述使用文档及实际设备结果为准。
