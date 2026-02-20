package it.adrian.code.handler.profile;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import it.adrian.code.util.database.Config;
import it.adrian.code.util.database.Querys;
import it.adrian.code.util.encryption.Encryption;
import it.adrian.code.util.json.JSON;
import it.adrian.code.util.web.Requests;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

public class HandlerUpdateProfileBiography implements HttpHandler {

    @Override
    public void handle(HttpExchange t) throws IOException {
        Requests.corsSettings(t);
        final String jwt = Requests.extractTokenFromHeader(t.getRequestHeaders().getFirst("Authorization"));
        if (jwt == null || !Querys.validateJWT(jwt)) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.UNAUTHORIZED, "token is invalid or expired cant retrieve userData information to complete this operation.");
            return;
        }

        if (!t.getRequestMethod().equalsIgnoreCase("POST")) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.METHOD_NOT_ALLOWED, "Invalid request method. Expected POST.");
            return;
        }

        String requestBody = readBody(t.getRequestBody());
        if (requestBody.isEmpty()) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.BAD_REQUEST, "Request body is empty.");
            return;
        }

        JsonNode body = JSON.parseStringToJson(requestBody);
        String biography = body.has("profile_biography") ? body.get("profile_biography").asText() : null;

        String responseJson;
        if (biography == null || biography.isEmpty()) {
            responseJson = "{\"error\": \"profile_biography is required\"}";
        } else {
            JsonNode session = Encryption.getSessionJSON(jwt);
            String currentUsername = session.get("username").asText();
            if (Querys.updateBiography(Objects.requireNonNull(Querys.findUserByUsername(currentUsername)).get("user_id"), biography)) {
                responseJson = "{\"success\": \"profile biography was updated for account " + currentUsername + "\"}";
            } else {
                responseJson = "{\"error\": \"cannot update profile biography for user " + currentUsername + "\"}";
            }
        }

        Headers headers = t.getResponseHeaders();
        headers.set("User-Agent", Config.CUSTOM_USER_AGENT);
        headers.set("Content-Type", "application/json");
        headers.set("Access-Control-Allow-Origin", Config.CORS_ORIGIN_PROTECTION);
        byte[] responseBytes = responseJson.getBytes(StandardCharsets.UTF_8);
        t.sendResponseHeaders(200, responseBytes.length);
        try (OutputStream os = t.getResponseBody()) {
            os.write(responseBytes);
        }
    }

    private String readBody(InputStream is) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            int c;
            while ((c = reader.read()) != -1) sb.append((char) c);
        }
        return sb.toString();
    }
}
