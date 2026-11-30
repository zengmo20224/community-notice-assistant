# 芋道源码基础

社区服务在 [ruoyi-vue-pro](https://github.com/YunaiV/ruoyi-vue-pro) 的 `master-jdk17` 分支源码及其 Maven 工程中作为 `yudao-module-community` 运行。此目录来自已检出的上游 Git 提交 `8e43004cf68a405cd3485f98f8a539b97ca6544a`，保留其 MIT 许可。

- `pom.xml` 保留芋道父工程的依赖管理和构建约定，并登记社区业务模块。
- `yudao-dependencies/` 保留芋道依赖清单，将 Spring Boot 升级到 3.5.16。
- `yudao-framework/yudao-common/` 保留上游公共框架源码和测试。
- `yudao-server/` 以芋道启动入口装配社区业务模块，打包网页资源。社区业务源码位于 `../server-spring/`。

芋道源码许可详见本目录的 [LICENSE](LICENSE)。

