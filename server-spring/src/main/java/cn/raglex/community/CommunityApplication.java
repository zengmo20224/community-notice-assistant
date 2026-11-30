package cn.raglex.community;

import cn.raglex.community.storage.LocalSetup;
import cn.raglex.community.storage.PrimaryDatabase;
import cn.raglex.community.voice.FreeVoiceCommand;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class CommunityApplication {
    public static boolean prepare(String[] args) throws Exception {
        String task = args.length == 0 ? "" : args[0];
        if ("free-voice".equals(task)) {
            FreeVoiceCommand.run(args);
            return false;
        }
        boolean demo = "demo-serve".equals(task);
        PrimaryDatabase.prepare(demo);
        if (demo || "setup-admin".equals(task)) {
            LocalSetup.run(task);
            if (!demo) {
                return false;
            }
        }
        return true;
    }
}
