# 社区通知助手 · Agent 启动部署建议书

交接日期：2026-11-29  
交接方式：完整可构建的精简源码；在新环境重新安装依赖、初始化数据库。此交接用于开发、联调和答辩演示。

## 1. 给接手 Agent 的任务

请在此源码基础上恢复并验证应用，沿用 Java Spring Boot + MySQL、Vue 3、微信原生小程序的现有实现。先读取本文件及 RUN_LOCAL.md、DEPLOYMENT.md、docs/技术设计说明书.md，再按下面步骤执行。完成源码构建、数据库准备、启动、双端验收，提供实际访问地址、日志摘要和测试结果。遇到错误先检查编译、端口、数据库、密钥配置、服务地址和权限，保持现有业务逻辑及数据完整。

本系统面向社区居民；长辈版以听通知、问社区及语音续问为主，标准版以原文与家庭关注为主，管理端处理通知、简版核对、更新、人工求助和澄清。保留原文溯源、拒答、优先级及个人答复隐私规则。

## 2. 包内目录与构建关系

| 路径 | 用途 |
| --- | --- |
| yudao/pom.xml | Maven 父工程，引用公共模块及社区业务模块 |
| yudao/yudao-server | Spring Boot 主入口，打包 Vue 静态网页 |
| server-spring/ | Java 社区业务、接口、数据库建表 SQL、单元及集成测试 |
| law_front/ | Vue 3 + Vite 网页源码，含标准版、长辈版及工作人员页面 |
| miniprogram/ | 微信原生小程序及测试；导入这个目录 |
| scripts/ | 启动、数据库、验证脚本；package-lock.json 供复装浏览器测试依赖 |
| docs/ | 需求、技术、操作说明、正式通知样本 |
| server-spring/src/main/resources/demo/ | 独立答辩库所需内置通知和演示音频 |
| .env.local.example | 配置项参考，实际值由新环境提供 |

依赖通过 Maven POM 和 npm 锁定文件重建。node_modules、dist、target、JAR、.git、.run、真实数据库、日志、浏览器快照、密钥及旧法律问答 Node 后端均已排除。保留上游开源许可证与第三方声明。

## 3. 环境准备

建议先在 Windows 11 x64 本地跑通，语音演示最完整。推荐 JDK 21 LTS（项目编译目标为 Java 17）、Maven 3.9.x、Node.js 24 LTS/npm、MySQL Server 8.0.x、Chrome/Edge、微信开发者工具。语音离线功能另需 FFmpeg、Vosk 中文模型，Windows 朗读需可用的简体中文桌面语音；首构建需访问 Maven/npm 依赖源。Linux 部署须预先配置 MySQL，离线 Windows 朗读不可直接使用。

检查 java -version、mvn -version、node -v、npm -v、mysqld --version、ffmpeg -version，确认当前工作目录为解压后含 yudao、server-spring 的根目录。推荐短路径，避免混用其他项目的 JDK 或数据库。不要将 npm 缓存、Maven 仓库或模型下载目录纳入项目源码。

## 4. Windows 本地启动（推荐）

在项目根目录的 PowerShell 执行，或使用相应双击脚本：

```powershell
# 构建网页和 Java JAR，脚本会 npm ci（缺依赖时）并执行 Maven verify
powershell -NoProfile -File scripts/spring-community.ps1 -Action build
# 可选：交互式配置云密钥
.\配置云服务.cmd
# 在交互终端初始化工作人员账号
.\设置工作人员密码.cmd
# 启动正常业务服务
powershell -NoProfile -File scripts/spring-community.ps1 -Action run -Port 8765
```

默认在 127.0.0.1:13316 初始化项目专用 MySQL 8（要求 mysqld.exe 在 PATH），账号加密记录保存在当前 Windows 用户的新 .run/mysql8 内。若端口已被其他项目占用，不要停止别人的进程；配置已有 MySQL 专用数据库并设置 COMMUNITY_DB_URL、COMMUNITY_DB_USER、COMMUNITY_DB_PASSWORD。由服务初始化建表和必要迁移。示例数据库名 raglex_community，需独立账号与本库内 CREATE、ALTER、读写等权限。

另开终端验证：

```powershell
Invoke-RestMethod http://127.0.0.1:8765/api/health
Invoke-RestMethod http://127.0.0.1:8765/api/notices
```

预期 health 数据中 backend=spring-boot、database=MySQL。正常新库没有现有通知，需要工作人员登录发布。

| 入口 | 地址 |
| --- | --- |
| 网页标准版 | http://127.0.0.1:8765/ |
| 网页长辈版 | http://127.0.0.1:8765/senior |
| 工作人员 | http://127.0.0.1:8765/staff |

关闭当前项目可用 停止社区助手.cmd 或脚本 -Action stop -Port 8765。无需结束其他 Java 或 MySQL 进程。

### 答辩演示

双击 答辩演示.cmd 或运行 scripts/spring-community.ps1 -Action demo -Port 8766（交互终端）。默认创建独立的 raglex_demo_* 数据库和随机临时工作人员密码，内置体检通知。若使用外部 MySQL，先确保 JDBC URL 指向专门新建的空 raglex_demo_* 库。不要对真实业务库执行 demo-serve，不要在报告、日志中暴露临时账户密码。演示时小程序配置地址同步改为 8766。

## 5. Linux / 服务器部署

配置 JDK 21、Maven、Node.js 24、MySQL 8。由数据库管理员准备项目独立数据库和数据库账号，环境变量注入：

```text
COMMUNITY_DB_URL=jdbc:mysql://127.0.0.1:3306/raglex_community?serverTimezone=Asia/Shanghai
COMMUNITY_DB_USER=raglex_app
COMMUNITY_DB_PASSWORD=<在私有环境注入>
COMMUNITY_BIND=127.0.0.1
COMMUNITY_PORT=8765
```

配置存储目录、备份及访问权限。示例文件不自动加载，请使用部署平台的私有环境变量或受控服务配置。执行：

```bash
# 前台构建并启动
bash deploy.sh
# 或手动构建
(cd law_front && npm ci && npm run build)
mvn -B -ntp -f yudao/pom.xml -pl yudao-server -am verify
# 在交互终端创建工作人员
(cd server-spring && java -Dfile.encoding=UTF-8 -jar ../yudao/yudao-server/target/yudao-server.jar setup-admin)
# 运行应用
(cd server-spring && java -Dfile.encoding=UTF-8 -jar ../yudao/yudao-server/target/yudao-server.jar)
```

上面 deploy.sh 路径与手动路径是两种选择，不要并行启动同端口实例。前台启动便于调试；生产应使用服务管理工具管理进程，运行目录为 server-spring，HTTPS 反向代理接入浏览器及小程序。数据库、缓存音频、额度账本存放在持久化目录。只有经用户批准才对外发布；不要自行开放数据库端口。

## 6. AI 与语音配置

- DEEPSEEK_API_KEY：云端摘要、通俗改写、问答所需。从用户授权的安全渠道重新配置；默认留空。无密钥时检查错误提示与原文退回；不能将离线规则或缓存答案冒充实时 DeepSeek 结果。
- TENCENTCLOUD_SECRET_ID、TENCENTCLOUD_SECRET_KEY：可选，识别/合成分别核实当天免费包与后付费关闭状态。仅需免费额度，经核实后按 docs/微信小程序语音.md 登记 COMMUNITY_FREE_VOICE_FILE 对应账本；无当天额度证明时不要调用云语音或擅自更新额度。
- 建议答辩优先使用本机 Vosk：从官方 https://alphacephei.com/vosk/models 下载 vosk-model-small-cn-0.22 中文模型（另行下载），保持目录含 am/final.mdl。Windows 放在 %USERPROFILE%\.cache\raglex-speech\vosk-model-small-cn-0.22，或将 COMMUNITY_VOSK_MODEL 指至模型实际绝对路径；FFmpeg 加入 PATH。可选 COMMUNITY_FFMPEG 指向 ffmpeg 可执行文件。使用本机合成时，Windows 需安装并启用中文桌面语音。
- Windows ASR 备用 COMMUNITY_WINDOWS_ASR=true 可选。Vosk 高置信且完整覆盖的追问才自动提交；不确定、腾讯仅返回文本或 Windows 备用识别均需要核对。设备无录音帧时可手动结束。
- COMMUNITY_WECHAT_APP_ID、COMMUNITY_WECHAT_APP_SECRET：微信居民登录功能需要匹配的已授权小程序凭据，AppSecret 仅在后端设置。游客听通知及 AI 问答可单独验证。
- COMMUNITY_CONTACT_PHONE：根据实际社区提供，禁止编造联系电话。

Windows 配置助手将云密钥保存在当前用户加密存储，无法直接迁移到其他机器或用户。Linux 使用私有环境注入。不要将密钥写入源码、文档、前端或小程序。真实提供服务前应对个人资料及通知数据另行备份和权限核查。

## 7. 微信小程序

1. 用微信开发者工具导入 miniprogram 目录，使用用户有开发权的小程序 AppID。包保留现有公开 AppID 配置；如果在其他账号下开发，确认授权后改成该账号的 AppID。
2. 修改 miniprogram/config.js 的 apiBaseUrl 指向实际服务；同机模拟器可用 http://127.0.0.1:8765（演示库 8766）。仅本地模拟器联调可临时选择不校验域名；请勿将其当作上线配置。
3. 真机体验需要设备可访问的 HTTPS 后端，并在微信管理后台设置 request 与 uploadFile 合法域名、麦克风隐私指引。确保后端健康后，再验证真机。不要用手机访问 127.0.0.1 期待连接电脑。
4. 验证相同通知的标准版标题阅读原文与家庭关注、长辈版听通知与问社区。点材料快捷问题后自动播报；点「继续追问」说「登记表丢了怎么办」，在支持分帧的录音设备上停顿后自动识别；听错时点「说错了，重说」，听清后自动播报回答；按提示打开原文出处。

## 8. Agent 验收清单

```bash
cd law_front
npm ci
npm test
npm run build
cd ..
node --test miniprogram/tests/*.test.js
mvn -B -ntp -f yudao/pom.xml -pl yudao-server -am verify
```

如需现成浏览器自动化测试：在 scripts 目录 npm ci，按测试脚本所需环境设置 Edge 或 Playwright。历史答辩验收视频、截图、历史运行 JSON 和部分重放结果未纳入此源码包；某些 scripts/*proof* 历史重放脚本需另备对应输入证据，不能当成部署前置。

依次验收并汇报：

- [ ] 网页成功请求 health 和 notices；正常页和长辈页可打开。
- [ ] 管理员创建并发布测试通知，生成智能摘要和口语简版；核对时间、地点、材料、对象和条件。
- [ ] 家属关注、长辈收听、追问、原文出处准确；通知更正优先并保留历史效力。
- [ ] 用合成音频验证清晰追问、带噪声重说、自动播放；记录实际识别提供者、请求情况、点击次数。
- [ ] 个人报名问题必须拒绝猜测，社区人工核实结果仅本人可见；家属只看到获授权内容及收听情况。
- [ ] 模型不可用、语音额度不可用、无麦克风权限时的界面提示和替代路径。
- [ ] 给出构建/测试命令结果、访问地址、测试数据范围、实际验证与未验证项。不把模拟器验证当成手机真机通过。

## 9. 迁移原机器的真实业务数据（按需单独办理）

这份交接包只包含代码及内置匿名示例，不包含历史通知库、居民、工作人员密码、报名记录、问答记录、用户文件、语音缓存或额度凭据。若需要还原现有数据库，先经用户明确授权后使用 MySQL 逻辑备份迁移到目标环境，单独加密传递，并在导入前确认目标专用库、做好回滚。不要直接复制 .run/mysql8、当前云凭据或旧账号配置。当前系统继续独立运行。

上游项目及第三方许可详见 LICENSE、yudao/UPSTREAM.md、law_front/public/third-party/ 和 miniprogram 中的许可声明。
