package it.adrian.code.service;

import it.adrian.code.web.exception.ApiException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class DirectDocumentServiceTest {
    @Test
    void documentNamesAndContentsAreCheckedBeforePersistence() {
        byte[] pdf = "%PDF-1.6\n%%EOF".getBytes(StandardCharsets.US_ASCII);
        byte[] zip = new byte[22];
        zip[0] = 'P'; zip[1] = 'K'; zip[2] = 5; zip[3] = 6;
        DirectDocumentService.validate("budget 2026.PDF", pdf);
        DirectDocumentService.validate("archive.zip", zip);
        DirectDocumentService.validate("Prüfung.txt", "Über".getBytes(StandardCharsets.UTF_8));
        DirectDocumentService.validate("List.csv", new byte[]{'a', ',', 'b'});
        for (String invalid : new String[]{"../file.pdf", "script.html", "name.pdf.exe", "script.svg",
                "bad\r\nname.pdf", "attachment.zip"}) {
            assertThrows(ApiException.class, () -> DirectDocumentService.validate(invalid, pdf));
        }
        assertThrows(ApiException.class, () -> DirectDocumentService.validate("file.pdf", zip));
        assertThrows(ApiException.class, () -> DirectDocumentService.validate("file.txt", new byte[]{0}));
        assertThrows(ApiException.class, () -> DirectDocumentService.validate("file.csv", new byte[0]));
        assertThrows(ApiException.class, () -> DirectDocumentService.validate("file.csv",
                new byte[DirectDocumentService.LIMIT + 1]));
    }
}
