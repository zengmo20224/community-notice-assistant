package cn.raglex.community.ai;

import cn.raglex.community.shared.PublicSources;
import java.util.Set;
import org.springframework.context.ApplicationContext;

/** Fill one existing public notice card from the local administration console. */
public final class LocalSummaryCommand {
    private LocalSummaryCommand() {}
    public static void run(ApplicationContext app, String[] args) {
        if(args.length!=3) throw new IllegalArgumentException("需要指定通知编号和已发布版本");
        long id=Long.parseLong(args[1]);
        int version=Integer.parseInt(args[2]);
        var doc=app.getBean(PublicSources.class).notice(id);
        if(((Number)doc.get("version")).intValue()!=version) throw new IllegalArgumentException("当前公开版本已变更");
        var result=app.getBean(NoticeTexts.class).backfill(doc);
        String status=String.valueOf(result.get("status"));
        if(!Set.of("generated","already_present").contains(status)) throw new IllegalStateException("摘要未保存，状态 "+status);
        System.out.println("通知 "+id+" 第 "+version+" 版 · "+status+" · "+result.get("summary"));
    }
}
