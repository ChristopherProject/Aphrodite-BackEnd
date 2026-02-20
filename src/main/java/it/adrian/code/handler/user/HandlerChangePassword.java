package it.adrian.code.handler.user;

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
import java.io.OutputStream;

public class HandlerChangePassword implements HttpHandler {

    @Override
    public void handle(HttpExchange t) throws IOException {
        Requests.corsSettings(t);
        final String jwt = Requests.extractTokenFromHeader(t.getRequestHeaders().getFirst("Authorization"));
        if (jwt == null || !Querys.validateJWT(jwt)) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.UNAUTHORIZED, "cannot change password for current user because jwt is expired or invalid.");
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
        String currentPassword = body.has("current_password") ? body.get("current_password").asText() : null;
        String newPassword = body.has("new_password") ? body.get("new_password").asText() : null;

        String responseJson;
        if (currentPassword == null || currentPassword.isEmpty() || newPassword == null || newPassword.isEmpty()) {
            responseJson = "{\"error\": \"current_password and new_password are required\"}";
        } else if (newPassword.length() < 8) {
            responseJson = "{\"error\": \"new_password must be at least 8 characters long\"}";
        } else {
            JsonNode session = Encryption.getSessionJSON(jwt);
            String currentUsername = session.get("username").asText();
            if (Querys.changePassword(currentUsername, currentPassword, newPassword)) {
                responseJson = "{\"success\": \"password was changed for account " + currentUsername + "\"}";
            } else {
                responseJson = "{\"error\": \"invalid current password or user not found\"}";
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
