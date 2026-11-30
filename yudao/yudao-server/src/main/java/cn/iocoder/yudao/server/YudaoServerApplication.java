package cn.iocoder.yudao.server;

import cn.raglex.community.CommunityApplication;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/**
 * 项目的启动类
 *
 * 如果你碰到启动的问题，请认真阅读 https://doc.iocoder.cn/quick-start/ 文章
 * 如果你碰到启动的问题，请认真阅读 https://doc.iocoder.cn/quick-start/ 文章
 * 如果你碰到启动的问题，请认真阅读 https://doc.iocoder.cn/quick-start/ 文章
 *
 * @author 芋道源码
 */
@SuppressWarnings("SpringComponentScan") // 忽略 IDEA 无法识别 ${yudao.info.base-package:cn.iocoder.yudao}
@SpringBootApplication(scanBasePackages = {"${yudao.info.base-package:cn.iocoder.yudao}.server", "${yudao.info.base-package:cn.iocoder.yudao}.module"})
@Import(CommunityApplication.class)
public class YudaoServerApplication {

    public static void main(String[] args) throws Exception {
        // 如果你碰到启动的问题，请认真阅读 https://doc.iocoder.cn/quick-start/ 文章
        // 如果你碰到启动的问题，请认真阅读 https://doc.iocoder.cn/quick-start/ 文章
        // 如果你碰到启动的问题，请认真阅读 https://doc.iocoder.cn/quick-start/ 文章

        if (CommunityApplication.prepare(args)) {
            if (args.length > 0 && ("backfill-summary".equals(args[0]) || "backfill-senior-briefs".equals(args[0]))) {
                try (var context = new org.springframework.boot.builder.SpringApplicationBuilder(YudaoServerApplication.class)
                        .web(org.springframework.boot.WebApplicationType.NONE).run()) {
                    if ("backfill-summary".equals(args[0])) cn.raglex.community.ai.LocalSummaryCommand.run(context,args);
                    else cn.raglex.community.ai.LocalBriefCommand.run(context,args);
                }
                return;
            }
            SpringApplication.run(YudaoServerApplication.class, args);
        }
//        new SpringApplicationBuilder(YudaoServerApplication.class)
//                .applicationStartup(new BufferingApplicationStartup(20480))
//                .run(args);

        // 如果你碰到启动的问题，请认真阅读 https://doc.iocoder.cn/quick-start/ 文章
        // 如果你碰到启动的问题，请认真阅读 https://doc.iocoder.cn/quick-start/ 文章
        // 如果你碰到启动的问题，请认真阅读 https://doc.iocoder.cn/quick-start/ 文章
    }

}
