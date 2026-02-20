package it.adrian.code.handler.profile;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import it.adrian.code.util.database.Config;
import it.adrian.code.util.database.Querys;
import it.adrian.code.util.encryption.Encryption;
import it.adrian.code.util.json.JSON;
import it.adrian.code.util.service.StorageService;
import it.adrian.code.util.web.Requests;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Objects;

public class HandlerUpdateProfilePhoto implements HttpHandler {

    @Override
    public void handle(HttpExchange t) throws IOException {
        Requests.corsSettings(t);
        final String jwt = Requests.extractTokenFromHeader(t.getRequestHeaders().getFirst("Authorization"));

        if (jwt == null || !Querys.validateJWT(jwt)) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.UNAUTHORIZED, "Token is invalid or expired. Cannot retrieve userData information to complete this operation.");
            return;
        }

        if (!t.getRequestMethod().equalsIgnoreCase("POST")) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.METHOD_NOT_ALLOWED, "Invalid request method. Expected POST.");
            return;
        }

        String contentType = t.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || (!contentType.startsWith("image/jpg") && !contentType.startsWith("image/jpeg") && !contentType.startsWith("image/png"))) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.BAD_REQUEST, "Invalid Content-Type. Expected image/jpg or image/png.");
            return;
        }

        JsonNode session = Encryption.getSessionJSON(jwt);
        String currentUsername = session.get("username").asText();
        String userID = Objects.requireNonNull(Querys.findUserByUsername(currentUsername)).get("user_id");

        String extension = contentType.contains("png") ? "png" : "jpg";
        String imageUrl = StorageService.upload(t.getRequestBody(), userID, extension, contentType, "profile_pic");

        String responseJson;
        if (Querys.updateProfilePhoto(userID, imageUrl)) {
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("profile_pic", imageUrl);
            responseJson = JSON.generateJSON(values).toPrettyString();
        } else {
            responseJson = "{\"error\": \"Cannot update profile photo for user " + currentUsername + "\"}";
        }

        Headers responseHeaders = t.getResponseHeaders();
        responseHeaders.set("User-Agent", Config.CUSTOM_USER_AGENT);
        responseHeaders.set("Content-Type", "application/json");
        responseHeaders.set("Access-Control-Allow-Origin", Config.CORS_ORIGIN_PROTECTION);
        byte[] responseBytes = responseJson.getBytes(StandardCharsets.UTF_8);
        t.sendResponseHeaders(200, responseBytes.length);
        try (OutputStream os = t.getResponseBody()) {
            os.write(responseBytes);
        }
    }
}
