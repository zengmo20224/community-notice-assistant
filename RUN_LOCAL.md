# 在 Windows 上运行芋道社区助手

1. 安装 JDK 17 或 21、Maven、Node.js，以及 MySQL Server 8.0。确保 java、mvn.cmd、npm.cmd、mysqld.exe 在 PATH 内。本机检验使用 JDK 21 和 MySQL 8.0.42。
2. 首次运行或修改前后端源码后，在仓库根目录运行 `powershell -ExecutionPolicy Bypass -File scripts/spring-community.ps1 -Action build`。重新构建前先双击「停止社区助手.cmd」关闭本项目应用。
3. 双击「配置云服务.cmd」，按需输入 DeepSeek 密钥和腾讯云身份。密钥保存在当前 Windows 账号的加密存储中。无密钥时仍能查看正式通知与已缓存朗读。
4. 双击「启动社区助手.cmd」。芋道 yudao-server 是唯一正式启动器。项目默认在 127.0.0.1:13316 启动自己的 MySQL，在 127.0.0.1:8765 提供网页和接口。双击「设置工作人员密码.cmd」可在交互终端设置管理账号。
5. 访问 http://127.0.0.1:8765/api/health ，应显示 backend 为 spring-boot、database 为 MySQL。网页入口为 http://127.0.0.1:8765/ ，工作人员入口为 /staff 。小程序开发者工具导入 miniprogram 目录，模拟器后端指向同一地址。
6. 「答辩演示.cmd」会为本次演示分配独立库和临时管理员密码，端口 8766。若外部数据库已配置，需要先切换到独立演示环境。

**网页的两个入口**　标准版首页可搜索公告、筛选家庭关注，点击标题直接阅读分段原文，也可以就这条通知提问。点页头「进入长辈版」进入 `/senior`，按「听通知」收听当前事项，听完停下，自选追问、重听或下一条。「找其他通知」可查已发布的公告。在同一份通知上切换版本可以继续查看该通知。浏览器会记住手动选择的版本，长辈版顶部可随时切回标准版。

本机 MySQL 数据目录位于 .run/mysql8。云服务凭据保存在当前 Windows 用户的加密存储中。更换电脑前应导出数据库并重新配置访问凭据。停止助手只关闭该端口项目自己的 Java 进程。手机真机访问需将小程序服务地址改为设备能访问的 HTTPS 地址。

**使用已有 MySQL**　将 COMMUNITY_DB_URL、COMMUNITY_DB_USER、COMMUNITY_DB_PASSWORD 放入启动进程的环境中。给该用户授予项目专用库上的建表与读写权限。需要迁移旧业务数据时显式设置 COMMUNITY_IMPORT_FROM 到只读的旧 SQLite 文件。


**复核芋道底座**　在仓库根目录执行 `mvn -B -ntp -f yudao/pom.xml -pl yudao-server -am verify`。产物为 `yudao/yudao-server/target/yudao-server.jar`，其启动清单指定芋道原启动类，内嵌 yudao-common 与 yudao-module-community。框架来源见 [芋道基线](yudao/UPSTREAM.md)。

**补齐旧版空摘要**　在本机有数据库管理权限的终端使用 `./scripts/spring-community.ps1 -Action summary -NoticeId 6 -NoticeVersion 2`。操作仅限当前已发布且摘要为空的匹配版本。已有摘要会直接返回，版本已变更会要求重新核对。

**离线普通话语音识别（可选）**　安装 FFmpeg 并加入 PATH。从 Vosk 官方模型目录下载并解压 `vosk-model-small-cn-0.22`，将其存放在 `%USERPROFILE%\.cache\raglex-speech\vosk-model-small-cn-0.22` （应含 `am/final.mdl`）。Windows 启动器将自动检测该本地模型；也可以在启动服务前将 `COMMUNITY_VOSK_MODEL` 设为其他已安装模型的绝对路径。如果 ffmpeg 不在 PATH，设 `COMMUNITY_FFMPEG` 为其可执行文件绝对路径。可设置 `COMMUNITY_LOCAL_ASR_AUTODETECT=false` 跳过启动器自动检测。可选 `COMMUNITY_WINDOWS_ASR=true` 允许使用 Windows 已安装的中文（中国）桌面语音识别（System.Speech 自由听写），该模式始终要求人工核对；Windows 模式不可用时请改用文字输入。默认没有配置本地模型与 Windows 识别时仍走原有腾讯云及其配额保护。离线识别仅在本机处理录音，不调用腾讯云 ASR；仅在 Vosk 每个词均达到置信阈值、时间覆盖足够、PCM 可闻声音没有明显落在未识别区域且完整文本满足检查时，才向长辈追问提供自动提交候选，其他结果需本人核对；仅凭文本结果的腾讯云识别和 Windows 识别不提供自动提交标志。小程序、网页还会校验隐私、问题范围与歧义。安装模型不影响文字问答与既有朗读配置。

本地识别最多等待 28 秒，（包含排队时间），并限制同一时刻只处理一段录音、另外最多等待一段录音 3 秒；其他请求收到稍后重试提示。若原生识别库异常卡住，服务不会无限排队；正在处理的状态可能持续，需通过项目启动器停止并重新启动社区服务。
