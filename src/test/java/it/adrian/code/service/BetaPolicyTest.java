package it.adrian.code.service;

import com.mongodb.client.MongoClients;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.PendingRegistrationRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BetaPolicyTest {
    private final GardenInvitations invites = mock(GardenInvitations.class);

    private MockEnvironment profile(String mode) {
        MockEnvironment result = new MockEnvironment().withProperty("APHRODITE_BETA_MODE",mode)
                .withProperty("APHRODITE_BETA_OPERATOR","Community test")
                .withProperty("APHRODITE_BETA_CONTACT","contact@example.test")
                .withProperty("APHRODITE_BETA_VERSION","v1")
                .withProperty("APHRODITE_BETA_BASIS","Simulated activity")
                .withProperty("APHRODITE_BETA_RECIPIENTS","No delivery")
                .withProperty("APHRODITE_BETA_RETENTION","Discard after run");
        result.setActiveProfiles("prod");
        return result;
    }

    @Test void newProductionRegistrationRequiresCompleteNoticeAndExplicitMode() {
        var empty = new MockEnvironment();
        empty.setActiveProfiles("prod");
        assertFalse(new BetaPolicy(empty,invites).notice().open());
        for (String mode : new String[]{"paused","typo","pilot","development",""}) {
            var policy = new BetaPolicy(profile(mode), invites);
            assertEquals("paused",policy.notice().mode());
            assertThrows(ApiException.class,()->policy.accept("v1",true,true));
        }
        for (String key : new String[]{"CONTACT","VERSION","OPERATOR","BASIS","RECIPIENTS","RETENTION"}) {
            var env = profile("public").withProperty("APHRODITE_BETA_"+key," ");
            assertFalse(new BetaPolicy(env,invites).notice().open());
        }
        assertFalse(new BetaPolicy(profile("public").withProperty("APHRODITE_BETA_CONTACT","not an address"),invites).notice().open());
        when(invites.active()).thenReturn(true);
        assertFalse(new BetaPolicy(profile("public"),invites).notice().open());
        assertTrue(new BetaPolicy(profile("pilot"),invites).notice().open());
    }

    @Test void receiptRequiresBothDeclarationsAndSurvivesOnlyWithinOneRevisionAndMode() {
        var policy = new BetaPolicy(profile("public"),invites);
        assertTrue(policy.notice().open());
        assertThrows(ApiException.class,()->policy.accept("v1",false,true));
        assertThrows(ApiException.class,()->policy.accept("v1",true,false));
        assertThrows(ApiException.class,()->policy.accept(null,true,true));
        assertThrows(ApiException.class,()->policy.verify(null));
        var stored = policy.accept("v1",true,true);
        policy.verify(stored);
        var changed = new BetaPolicy(profile("public").withProperty("APHRODITE_BETA_VERSION","v2"),invites);
        assertThrows(ApiException.class,()->changed.verify(stored));
        assertThrows(ApiException.class,()->new BetaPolicy(profile("paused"),invites).verify(stored));
        when(invites.active()).thenReturn(true);
        assertThrows(ApiException.class,()->new BetaPolicy(profile("pilot"),invites).verify(stored));
    }

    @Test void unchangedDevelopmentFlowDoesNotInventAcceptance() {
        var policy = new BetaPolicy(new MockEnvironment(),invites);
        assertNull(policy.accept(null,false,false));
        policy.verify(null);
    }

    @Test @EnabledIfEnvironmentVariable(named="APHRODITE_INTEGRATION",matches="true")
    void pauseDuringSignupKeepsExistingAccountsAvailableWithoutBackfillingDeclarations() throws Exception {
        try (var client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000")) {
            var db = client.getDatabase("aphrodite_test_"+UUID.randomUUID());
            try {
                var users = new UserRepository(db);
                var pending = new PendingRegistrationRepository(db);
                var mail = mock(MailService.class);
                var settings = new AphroditeProperties();
                var passwords = new PasswordService();
                var sessions = mock(RefreshTokenService.class);
                var garden = new GardenSurvey(db, invites);
                var oldId = users.createUser("existing", "+390001111", passwords.hash("test-only"));
                var before = new RegistrationService(pending, garden, invites,
                        new BetaPolicy(profile("public"), invites), users, passwords, mail, new SmsService(settings),
                        sessions, new RateLimiter(), settings);
                var id = before.start("someone", "test-only", "+39", "0002222", "next@example.test",
                        OtpChannel.EMAIL, null, "v1", true, true);
                var otp = ArgumentCaptor.forClass(String.class);
                verify(mail).sendOtp(eq("next@example.test"), eq("someone"), otp.capture());

                // Restart the services on the same database with admissions paused.
                var paused = new RegistrationService(pending, garden, invites,
                        new BetaPolicy(profile("paused"), invites), users, passwords, mail, new SmsService(settings),
                        sessions, new RateLimiter(), settings);
                assertThrows(ApiException.class, () -> paused.confirm(id, otp.getValue()));
                assertFalse(users.existsByUsername("someone"));
                verifyNoInteractions(sessions);
                when(sessions.issueNew(eq("existing"), eq(oldId), anyString(), eq("user")))
                        .thenReturn(new AuthTokens("test-access", "test-refresh"));
                var auth = new AuthService(users, passwords, mock(TwoFactorService.class), sessions,
                        new RateLimiter(), settings);
                assertEquals("ok", auth.login("existing", "test-only").get("state"));
                assertFalse(users.findById(oldId).orElseThrow().containsKey("beta_agreement"));
            } finally { db.drop(); }
        }
    }

    @Test @EnabledIfEnvironmentVariable(named="APHRODITE_INTEGRATION",matches="true")
    void signupStoresMinimalVersionedReceiptOnAccountAndExportsIt() throws Exception {
        try (var client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000")) {
            var db = client.getDatabase("aphrodite_test_"+UUID.randomUUID());
            try {
                var users = new UserRepository(db);
                var pending = new PendingRegistrationRepository(db);
                var mail = mock(MailService.class);
                var settings = new AphroditeProperties();
                var registration = new RegistrationService(pending, new GardenSurvey(db,invites), invites,
                        new BetaPolicy(profile("public"),invites), users,new PasswordService(),mail,new SmsService(settings),
                        mock(RefreshTokenService.class), new RateLimiter(),settings);
                assertThrows(ApiException.class,()->registration.start("testuser","test-only","+39","123456789",
                        "test@example.test",OtpChannel.SMS,null,"v1",true,true));
                assertThrows(ApiException.class,()->registration.start("testuser","test-only","+39","123456789",
                        "test@example.test",OtpChannel.EMAIL,null,"v1",true,false));
                verifyNoInteractions(mail);
                var id = registration.start("testuser","test-only","+39","123456789","test@example.test",
                        OtpChannel.EMAIL,null,"v1",true,true);
                var otp = ArgumentCaptor.forClass(String.class);
                verify(mail).sendOtp(eq("test@example.test"),eq("testuser"),otp.capture());
                var receipt = pending.findById(id).orElseThrow().get("beta_agreement");
                registration.confirm(id,otp.getValue());
                assertTrue(pending.findById(id).isEmpty());
                assertNotNull(receipt);
                var account = users.findByUsername("testuser").orElseThrow();
                assertEquals(receipt,account.get("beta_agreement"));
                assertEquals(receipt,AccountArchive.profile(account).get("beta_agreement"));
            } finally { db.drop(); }
        }
    }
}
