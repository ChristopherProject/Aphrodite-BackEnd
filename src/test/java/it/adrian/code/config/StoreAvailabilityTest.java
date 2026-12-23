package it.adrian.code.config;

import com.mongodb.MongoTimeoutException;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.web.exception.GlobalExceptionHandler;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StoreAvailabilityTest {
    @Test
    void readinessFollowsDatabaseRecoveryAndOverloadIsTemporary() {
        var database = mock(MongoDatabase.class);
        var busy = new MongoTimeoutException("pool wait timed out");
        when(database.runCommand(new Document("ping", 1))).thenThrow(busy).thenReturn(new Document("ok", 1));
        var probe = new MongoConfig().messageStore(database);
        assertEquals(Status.DOWN, probe.health().getStatus());
        assertEquals(Status.UP, probe.health().getStatus());

        var props = new AphroditeProperties();
        props.setUserAgent("Aphrodite");
        var response = new GlobalExceptionHandler(props).storeBusy(busy);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        props.getMongoTimeouts().setPoolWaitMs(0);
        assertThrows(IllegalArgumentException.class, () -> new MongoConfig().mongoClient(props));
    }
}
