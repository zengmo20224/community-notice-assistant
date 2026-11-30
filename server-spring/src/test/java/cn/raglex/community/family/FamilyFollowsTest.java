package cn.raglex.community.family;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import cn.raglex.community.lifecycle.ServiceLifecycle;
import cn.raglex.community.ai.SeniorBriefs;
import cn.raglex.community.shared.PublicSources;
import cn.raglex.community.shared.ApiError;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class FamilyFollowsTest {
    @Test
    void acknowledgmentIsPrivateCurrentIdempotentAndScopedToBuilding() {
        try (var data = new SingleConnectionDataSource("jdbc:sqlite::memory:", "", "", true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql"),
                new ClassPathResource("db/family-schema.sql")).execute(data);
            var db = new JdbcTemplate(data);
            db.update("insert into users(id,username,email,password_hash) values (1,'one','one@mail.test','x'), (2,'two','two@mail.test','x')");
            var sources = mock(PublicSources.class);
            var lifecycle = mock(ServiceLifecycle.class);
            when(sources.documents(7)).thenReturn(List.of(document(7, 1, List.of(rule("3号楼","大厅")))));
            when(lifecycle.snapshot(eq(7L), eq("3号楼"), anyString())).thenReturn(Map.of("results", List.of()));
            var snapshots = new FamilySnapshot(sources, lifecycle, mock(SeniorBriefs.class), new ObjectMapper(), 8);
            var follows = new FamilyFollows(db, snapshots);
            var entry = follows.follow(1, 7, "3号楼");
            assertEquals("pending", entry.status());
            String initial = entry.revision();
            assertEquals("relayed", follows.acknowledge(1, 7, "3号楼", initial).status());
            assertEquals("relayed", follows.acknowledge(1, 7, "3号楼", initial).status());
            assertEquals(404, assertThrows(ApiError.class, () -> follows.acknowledge(2, 7, "3号楼", initial)).status());
            when(sources.documents(7)).thenReturn(List.of(document(7, 1, List.of(rule("3号楼","大厅"))),
                document(8, 1, List.of(rule("5号楼","门卫室")))));
            assertEquals("relayed", follows.list(1).get(0).status());
            when(lifecycle.snapshot(eq(7L), eq("3号楼"), anyString())).thenReturn(Map.of("results",
                List.of(Map.of("item","资格复核","status","paused","effective_from","2020-01-01"))));
            var changed = follows.list(1).get(0);
            assertEquals("relay_again", changed.status());
            assertNotEquals(initial, changed.revision());
            assertEquals(409, assertThrows(ApiError.class, () -> follows.acknowledge(1, 7, "3号楼", initial)).status());
            assertEquals("relayed", follows.acknowledge(1, 7, "3号楼", changed.revision()).status());
            when(sources.documents(7)).thenThrow(new ApiError(404, "公告已撤下"));
            assertEquals("relay_again", follows.list(1).get(0).status());
            assertEquals("withdrawn", follows.list(1).get(0).availability());
            follows.remove(1, 7, "3号楼");
            assertTrue(follows.list(1).isEmpty());
        }
    }

    @Test
    void onlyMeaningfulFutureArrangementOrApplicableStatusChangesChangeTheSignature() {
        var sources = mock(PublicSources.class);
        var lifecycle = mock(ServiceLifecycle.class);
        var snapshots = new FamilySnapshot(sources, lifecycle, mock(SeniorBriefs.class), new ObjectMapper(), 8);
        when(lifecycle.snapshot(eq(7L), anyString(), anyString())).thenReturn(Map.of("results", List.of()));
        var base = document(7, 1, List.of(rule("3号楼","大厅"), rule("4号楼","大厅")));
        when(sources.documents(7)).thenReturn(List.of(base));
        String baseline = snapshots.read(7, "3号楼", "").signature();
        String fourthBuilding = snapshots.read(7, "4号楼", "").signature();
        var same = Map.<String,Object>of("building","3号楼","field","place","value","大厅","paragraph",1,"effective_from","2099-01-01");
        when(sources.documents(7)).thenReturn(List.of(base, document(8,1,List.of(same))));
        assertEquals(baseline, snapshots.read(7, "3号楼", "").signature());
        var moved = Map.<String,Object>of("building","3号楼","field","place","value","服务站","paragraph",1,"effective_from","2099-01-01");
        when(sources.documents(7)).thenReturn(List.of(base, document(8,1,List.of(moved))));
        var future = snapshots.read(7, "3号楼", "");
        assertNotEquals(baseline, future.signature());
        assertEquals(fourthBuilding, snapshots.read(7, "4号楼", "").signature());
        assertEquals("大厅", FamilySnapshot.rows(future.current(), "rows").get(0).get("value"));
        assertEquals("2099-01-01", future.upcoming().get(0).get("date"));
        assertEquals("服务站", FamilySnapshot.rows(future.upcoming().get(0), "rows").get(0).get("value"));
        var pause = Map.<String,Object>of("effective_from","2099-02-01","status","paused");
        when(lifecycle.snapshot(eq(7L), eq("3号楼"), anyString())).thenReturn(Map.of("results",
            List.of(Map.of("item","资格复核","status","unconfirmed","upcoming",List.of(pause)))));
        var pausedLater = snapshots.read(7, "3号楼", "");
        assertNotEquals(future.signature(), pausedLater.signature());
        assertEquals(pause, FamilySnapshot.rows(pausedLater.serviceStatuses().get(0), "upcoming").get(0));
        assertEquals(fourthBuilding, snapshots.read(7, "4号楼", "").signature());
        when(lifecycle.snapshot(eq(7L), eq("3号楼"), anyString())).thenReturn(Map.of("results",
            List.of(Map.of("item","资格复核","status","unconfirmed","review_required",true))));
        assertNotEquals(future.signature(), snapshots.read(7, "3号楼", "").signature());
        when(lifecycle.snapshot(eq(7L), anyString(), anyString())).thenReturn(Map.of("results", List.of()));
        var futureOnly = document(7,1,List.of(moved));
        when(sources.documents(7)).thenReturn(List.of(futureOnly));
        String futureOnlySignature = snapshots.read(7, "3号楼", "").signature();
        when(sources.documents(7)).thenReturn(List.of(futureOnly, document(8,1,List.of(rule("4号楼","大厅")))));
        assertEquals(futureOnlySignature, snapshots.read(7, "3号楼", "").signature());
    }

    @Test
    void suppressesTheOldTimeAndPlaceOnlyForRestrictedBuildingAndStage() {
        var sources = mock(PublicSources.class);
        var lifecycle = mock(ServiceLifecycle.class);
        var snapshots = new FamilySnapshot(sources, lifecycle, mock(SeniorBriefs.class), new ObjectMapper(), 8);
        var timing = Map.<String,Object>of("building","3号楼","field","time","value","09:00","paragraph",1);
        var materials = Map.<String,Object>of("building","3号楼","field","materials","value","身份证","paragraph",1);
        var base = document(7, 1, List.of(rule("3号楼","大厅"), rule("4号楼","门厅"), timing, materials));
        var moved = Map.<String,Object>of("building","3号楼","field","place","value","服务站","paragraph",1,"effective_from","2099-01-02");
        when(sources.documents(7)).thenReturn(List.of(base, document(8,1,List.of(moved))));
        when(lifecycle.snapshot(eq(7L), anyString(), anyString())).thenReturn(Map.of("results", List.of()));
        var source = Map.of("notice_id",7,"version",1,"paragraph",2);
        var pause = Map.<String,Object>of("item","资格复核","status","paused","effective_from","2099-01-01","citation",source);
        var resume = Map.<String,Object>of("item","资格复核","status","resumed","effective_from","2099-01-03");
        when(lifecycle.snapshot(eq(7L), eq("3号楼"), anyString())).thenReturn(Map.of("results",
            List.of(Map.of("item","资格复核","status","normal","upcoming",List.of(pause,resume)))));
        when(lifecycle.snapshot(7, "3号楼", "2099-01-01")).thenReturn(Map.of("results", List.of(pause)));
        when(lifecycle.snapshot(7, "3号楼", "2099-01-02")).thenReturn(Map.of("results", List.of(pause)));
        when(lifecycle.snapshot(7, "3号楼", "2099-01-03")).thenReturn(Map.of("results", List.of(resume)));
        var futurePause = snapshots.read(7, "3号楼", "");
        assertEquals(List.of("time", "place", "materials"), fieldNames(futurePause.current()));
        assertEquals("2099-01-01", futurePause.upcoming().get(0).get("date"));
        assertEquals(true, futurePause.upcoming().get(0).get("schedule_restricted"));
        assertEquals(List.of("materials"), fieldNames(futurePause.upcoming().get(0)));
        assertEquals(source, FamilySnapshot.rows(futurePause.serviceStatuses().get(0), "upcoming").get(0).get("citation"));
        assertEquals("2099-01-03", futurePause.upcoming().get(1).get("date"));
        assertEquals(List.of("time", "place", "materials"), fieldNames(futurePause.upcoming().get(1)));
        when(lifecycle.snapshot(eq(7L), eq("3号楼"), anyString())).thenReturn(Map.of("results", List.of(pause)));
        assertEquals(List.of("materials"), fieldNames(snapshots.read(7, "3号楼", "").current()));
        assertEquals(List.of("place"), fieldNames(snapshots.read(7, "4号楼", "").current()));
    }

    @Test
    void unstructuredCorrectionRequestsReviewOnlyWithinKnownScope() {
        var sources = mock(PublicSources.class);
        var lifecycle = mock(ServiceLifecycle.class);
        when(lifecycle.snapshot(eq(7L), anyString(), anyString())).thenReturn(Map.of("results", List.of()));
        var snapshots = new FamilySnapshot(sources, lifecycle, mock(SeniorBriefs.class), new ObjectMapper(), 8);
        var base = document(7, 1, List.of(rule("3号楼","大厅"), rule("4号楼","门厅")));
        when(sources.documents(7)).thenReturn(List.of(base));
        String three = snapshots.read(7, "3号楼", "").signature();
        String four = snapshots.read(7, "4号楼", "").signature();
        var scopedText = Map.<String,Object>of("id", 8, "paragraphs", List.of(Map.of("text", "３ 号楼调整地点，请核实。")));
        when(sources.documents(7)).thenReturn(List.of(base, scopedText));
        var changed = snapshots.read(7, "3号楼", "");
        assertNotEquals(three, changed.signature());
        assertTrue(fieldNames(changed.current()).isEmpty());
        assertEquals(four, snapshots.read(7, "4号楼", "").signature());

        var vagueText = Map.<String,Object>of("id", 9, "paragraphs", List.of(Map.of("text", "办理地点可能有所调整。")));
        when(sources.documents(7)).thenReturn(List.of(base, vagueText));
        var uncertain = snapshots.read(7, "3号楼", "");
        assertNotEquals(three, uncertain.signature());
        assertEquals(true, uncertain.current().get("unscoped_text_review"));
        assertTrue(fieldNames(uncertain.current()).isEmpty());
        assertTrue(uncertain.upcoming().isEmpty());
    }

    @Test
    void followsInheritUnscopedApprovedLocationAndMaterialsFromOriginalFixture() throws Exception {
        var json = new ObjectMapper();
        var fixture = json.readTree(new ClassPathResource("demo/health.json").getInputStream());
        var base = Map.<String,Object>of("id",6,"version",2,"title",fixture.get("title").asText(),"rules",List.of(),
            "paragraphs",cn.raglex.community.notice.NoticeRules.paragraphs(fixture.get("body").asText()));
        var sources = mock(PublicSources.class);
        var lifecycle = mock(ServiceLifecycle.class);
        var briefs = mock(SeniorBriefs.class);
        var snapshots = new FamilySnapshot(sources, lifecycle, briefs, json, 8);
        var points = new com.fasterxml.jackson.core.type.TypeReference<List<Map<String,Object>>>() {};
        when(briefs.approvedPoints(base)).thenReturn(json.convertValue(fixture.get("points"), points));
        when(lifecycle.snapshot(eq(6L), anyString(), anyString())).thenReturn(Map.of("results", List.of()));
        when(sources.documents(6)).thenReturn(List.of(base));
        assertTrue(snapshots.canFollow(6, "3号楼"));
        assertTrue(snapshots.canFollow(6, "4号楼"));
        var before = snapshots.read(6, "3号楼", "");
        assertTrue(FamilySnapshot.rows(before.current(), "rows").stream().anyMatch(row ->
            "place".equals(row.get("field")) && row.get("value").toString().contains("请从东门进入")));
        String fourth = snapshots.read(6, "4号楼", "").signature();
        var correction = Map.<String,Object>of("id",7,"version",1,"title","3号楼更正","rules",
            List.of(rule("3号楼", "请从北门进入")), "paragraphs", List.of(Map.of("text", "3号楼请从北门进入。")));
        when(sources.documents(6)).thenReturn(List.of(base, correction));
        var changed = snapshots.read(6, "3号楼", "");
        assertNotEquals(before.signature(), changed.signature());
        assertTrue(FamilySnapshot.rows(changed.current(), "rows").stream().anyMatch(row ->
            "materials".equals(row.get("field")) && row.get("value").toString().contains("身份证原件")));
        assertEquals(fourth, snapshots.read(6, "4号楼", "").signature());
    }

    private static List<String> fieldNames(Map<String,Object> arrangement) {
        return FamilySnapshot.rows(arrangement, "rows").stream().map(row -> (String) row.get("field")).toList();
    }

    private static Map<String,Object> document(long id, int version, List<Map<String,Object>> rules) {
        return Map.of("id",id,"version",version,"title","资格复核通知","rules",rules,
            "paragraphs",List.of(Map.of("text","请到指定地点办理。")));
    }

    private static Map<String,Object> rule(String building, String place) {
        return Map.of("building",building,"field","place","value",place,"paragraph",1);
    }
}
