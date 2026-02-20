package it.adrian.code.handler.media;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import it.adrian.code.util.database.Config;
import it.adrian.code.util.database.Querys;
import it.adrian.code.util.encryption.Encryption;
import it.adrian.code.util.math.MathUtil;
import it.adrian.code.util.service.StorageService;
import it.adrian.code.util.web.Requests;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

public class HandlerSendPhoto implements HttpHandler {

    @Override
    public void handle(HttpExchange t) throws IOException {
        Requests.corsSettings(t);
        final String jwt = Requests.extractTokenFromHeader(t.getRequestHeaders().getFirst("Authorization"));

        if (jwt == null || !Querys.validateJWT(jwt)) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.UNAUTHORIZED, "Token is invalid or expired.");
            return;
        }

        if (!t.getRequestMethod().equalsIgnoreCase("POST")) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.METHOD_NOT_ALLOWED, "Invalid request method. Expected POST.");
            return;
        }

        String query = t.getRequestURI().getQuery();
        Map<String, String> queryParams = Querys.parseURLQuery(query);
        String chatId = queryParams.get("chat_id");

        if (chatId == null || chatId.isEmpty()) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.BAD_REQUEST, "Missing chat_id parameter.");
            return;
        }

        if (Querys.findUserById(chatId) == null) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.BAD_REQUEST, "Recipient user not found.");
            return;
        }

        String contentType = t.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || (!contentType.startsWith("image/jpg") && !contentType.startsWith("image/jpeg") && !contentType.startsWith("image/png"))) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.BAD_REQUEST, "Invalid Content-Type. Expected image/jpg or image/png.");
            return;
        }

        JsonNode session = Encryption.getSessionJSON(jwt);
        String userID = Objects.requireNonNull(Querys.findUserByUsername(session.get("username").asText())).get("user_id");

        String extension = contentType.contains("png") ? "png" : "jpg";
        String mediaUrl = StorageService.upload(t.getRequestBody(), userID, extension, contentType, "photo");

        String responseJson;
        if (Querys.sendMessage(userID, chatId, mediaUrl, MathUtil.getUnixTimestampEpoch())) {
            responseJson = "{\"success\": \"photo sent to " + Querys.findUserById(chatId).get("username") + "\", \"media_url\": \"" + mediaUrl + "\"}";
        } else {
            responseJson = "{\"error\": \"cannot send photo. Check you are friends with this user.\"}";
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
