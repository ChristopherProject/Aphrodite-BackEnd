package it.adrian.code.service;

import it.adrian.code.repository.MessageRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class DirectDocumentService {
    public static final int LIMIT = 8 * 1024 * 1024;
    private static final Set<String> EXTENSIONS = Set.of("pdf", "zip", "txt", "csv");
    private final MediaService media;
    private final MessageRepository messages;
    private final RealtimeNotifier events;

    public record Download(String name, byte[] bytes) {}

    private static String extension(String name) {
        return name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }

    public static boolean supported(String name) {
        return name != null && name.lastIndexOf('.') > 0 && EXTENSIONS.contains(extension(name));
    }

    static void validate(String name, byte[] bytes) {
        if (!supported(name) || !name.matches("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} _.()\\-]{0,119}")
                || bytes.length == 0 || bytes.length > LIMIT) {
            throw ApiException.badRequest("unsupported filename or size");
        }
        // Never open archives or render documents. Downloads are always opaque attachments.
        boolean valid = switch (extension(name)) {
            case "pdf" -> bytes.length >= 8 && new String(bytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-");
            case "zip" -> bytes.length >= 22 && bytes[0] == 'P' && bytes[1] == 'K'
                    && ((bytes[2] == 3 && bytes[3] == 4) || (bytes[2] == 5 && bytes[3] == 6));
            default -> text(bytes);
        };
        if (!valid) throw ApiException.badRequest("invalid document content");
    }

    private static boolean text(byte[] bytes) {
        try {
            var value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
            return value.chars().noneMatch(c -> c == 0);
        } catch (CharacterCodingException invalid) {
            return false;
        }
    }

    public String upload(String owner, String peer, MultipartFile file) throws IOException {
        media.guardMessageGate(owner, peer);
        String name = file.getOriginalFilename();
        if (file.getSize() > LIMIT) throw ApiException.badRequest("document too large");
        byte[] bytes = file.getBytes();
        validate(name, bytes);
        String id = messages.insertDocument(owner, peer, name, bytes);
        events.notifyNewMessage(peer, owner, id, null);
        return id;
    }

    public String uploadSealed(String owner, String peer, String envelope, byte[] ciphertext) {
        media.guardMessageGate(owner, peer);
        if (!ChatEnvelopeService.encrypted(envelope) || ciphertext == null
                || ciphertext.length <= 16 || ciphertext.length > 49 * 1024 * 1024 + 16) {
            throw ApiException.badRequest("invalid encrypted file");
        }
        String id = messages.insertSealedDocument(owner, peer, envelope, ciphertext);
        events.notifyNewMessage(peer, owner, id, null);
        return id;
    }

    public Download download(String owner, String id) {
        var row = messages.findDirectForParticipant(id, owner)
                .filter(d -> d.containsKey("document_size"))
                .orElseThrow(() -> ApiException.notFound("document unavailable"));
        String name = row.getString("message");
        if (ChatEnvelopeService.encrypted(name)) return new Download("file.bin", messages.sealedBytes(id));
        var data = messages.documentBytes(owner, id).orElseThrow(() -> ApiException.notFound("document unavailable"));
        validate(name, data);
        return new Download(name, data);
    }
}
