# 芋道 Spring Boot 部署

单实例应用由 MySQL、芋道 yudao-server 可执行 JAR 和后端文件目录组成。编译目标为 Java 17，Vue 的 dist 会随 JAR 一起发布。Windows 的项目专用 MySQL 启动步骤见 [本机使用说明](RUN_LOCAL.md)。

Linux 环境先创建独立 MySQL 8 数据库及专用账号，通过环境设置 COMMUNITY_DB_URL、COMMUNITY_DB_USER 和 COMMUNITY_DB_PASSWORD。从仓库根目录执行 bash deploy.sh 构建网页、运行 Maven 校验并启动应用。设置 COMMUNITY_BIND、COMMUNITY_PORT 调整监听地址。对外提供服务时以反向代理终结 HTTPS，限制数据库网络访问。

DEEPSEEK_API_KEY 供后端使用。COMMUNITY_CONTACT_PHONE 应由社区提供，未配置且原文未载明时仅提示联系社区。腾讯语音仅在已核实的当日免费额度内请求。核准音频缓存存于 COMMUNITY_AUDIO_DATABASE，免费额度确认记录由 COMMUNITY_FREE_VOICE_FILE 指定。迁移时备份 MySQL、音频及额度账本，限制备份访问。会话和朗读凭证随服务重启失效，居民刷新页面后可重新取得。

Chrome 和 Edge 可直接打开网页。微信小程序手机体验版另需有效 AppID、已配置的合法请求域名及手机可访问的服务部署。
