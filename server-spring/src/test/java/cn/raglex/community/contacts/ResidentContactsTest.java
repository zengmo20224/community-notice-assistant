package cn.raglex.community.contacts;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import cn.raglex.community.auth.StaffAuth;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;

class ResidentContactsTest {
    @Test
    void consentScopesMultipleFamilyLinksBuildingAndPrimary() {
        try (var data = new SingleConnectionDataSource("jdbc:sqlite::memory:", "", "", true)) {
            var db = database(data);
            var service = new ResidentContacts(db);
            assertEquals("", service.building(1));
            service.save(1, "李阿姨", true, "3", "13800000001");
            service.save(4, "吴叔叔", true, "", "");
            service.invite(2, "elder");
            service.invite(2, "elder");
            service.invite(3, "elder");
            service.invite(2, "elder_two");
            assertEquals(List.of(), service.view(2).get("elders"));
            assertEquals(List.of(), service.view(2).get("sent"));
            assertEquals(List.of(new ResidentContacts.Relation(2, "first", false),
                new ResidentContacts.Relation(3, "second", false)), service.view(1).get("family"));
            assertEquals(403, assertThrows(ApiError.class, () -> service.requireAccess(2, 1)).status());
            assertEquals(403, assertThrows(ApiError.class, () -> service.setPrimary(1, 2L)).status());

            service.respond(1, 2, true);
            service.respond(1, 3, true);
            service.respond(4, 2, true);
            service.setPrimary(1, 2L);
            assertEquals(new ResidentContacts.Contact(2, "first"), service.primary(1));
            assertEquals("3号楼", service.requireBuilding(2, 1, ""));
            assertEquals("3号楼", service.requireBuilding(3, 1, "3"));
            assertEquals(403, assertThrows(ApiError.class, () -> service.requireBuilding(2, 1, "4号楼")).status());
            assertEquals(400, assertThrows(ApiError.class, () -> service.requireBuilding(2, 4, "")).status());
            assertEquals(List.of(new ResidentContacts.Elder(1, "李阿姨", true, "3号楼"),
                new ResidentContacts.Elder(4, "吴叔叔", true, "")), service.view(2).get("elders"));
            assertFalse(service.view(2).toString().contains("13800000001"));
            assertEquals("13800000001", service.phone(1));

            service.leave(2, 1);
            assertNull(service.primary(1));
            assertEquals(403, assertThrows(ApiError.class, () -> service.requireAccess(2, 1)).status());
            service.requireAccess(3, 1);
            service.setPrimary(1, 3L);
            db.update("UPDATE users SET is_active=false WHERE id=3");
            assertNull(service.primary(1));
            assertEquals(403, assertThrows(ApiError.class, () -> service.requireAccess(3, 1)).status());
            service.save(1, "李阿姨", false, "", "");
            assertEquals(List.of(), service.view(1).get("family"));
            assertEquals("", service.phone(1));
        }
    }

    @Test
    void wechatCannotCreateUnlessRequestedAndCannotOverwriteAnExistingBinding() {
        try (var data = new SingleConnectionDataSource("jdbc:sqlite::memory:", "", "", true)) {
            var db = database(data);
            var exchange = mock(WechatSession.class);
            var identity = new WechatSession.Identity("test-app", "test-openid");
            when(exchange.exchange("code")).thenReturn(identity);
            var auth = mock(StaffAuth.class);
            when(auth.loginResident(anyLong())).thenAnswer(call -> Map.of("resident", call.getArgument(0)));
            var login = new WechatSignIn(auth, exchange, new ResidentContacts(db), mock(Limits.class), db,
                new TransactionTemplate(new DataSourceTransactionManager(data)));
            var request = new MockHttpServletRequest();
            var existing = new WechatSignIn.Login("code", false);
            assertEquals(404, assertThrows(ApiError.class, () -> login.login(existing, request)).status());
            assertEquals(4L, count(db));
            login.bind(2, existing);
            assertEquals(2L, login.login(existing, request).get("resident"));
            assertEquals(409, assertThrows(ApiError.class, () -> login.bind(3, existing)).status());
            when(exchange.exchange("code")).thenReturn(new WechatSession.Identity("test-app", "new-openid"));
            var created = login.login(new WechatSignIn.Login("code", true), request);
            assertEquals(5L, count(db));
            assertEquals(created, login.login(existing, request));
        }
    }

    @Test
    void wechatConfigurationMissingNeverYieldsAnIdentity() {
        var session = new WechatSession("", "", new ObjectMapper());
        assertEquals(503, assertThrows(ApiError.class, () -> session.exchange("test-code")).status());
    }

    private static long count(JdbcTemplate db) {
        return db.queryForObject("SELECT COUNT(*) FROM users", Long.class);
    }

    private static JdbcTemplate database(SingleConnectionDataSource data) {
        new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql"),
            new ClassPathResource("db/resident-schema.sql")).execute(data);
        var db = new JdbcTemplate(data);
        var names = List.of("elder", "first", "second", "elder_two");
        for (int i=0; i<names.size(); i++) {
            String name = names.get(i);
            db.update("INSERT INTO users (id,username,email,password_hash,role,is_active) VALUES (?,?,?,'test','user',true)",
                i+1, name, name + "@mail.test");
        }
        return db;
    }
}
