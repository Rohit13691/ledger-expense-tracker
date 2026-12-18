package com.expenses;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.springframework.ai.content.Media;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.server.ResponseStatusException;

final class EmailReceipt {
    private static final int MAX_ATTACHMENT_BYTES = 8 * 1024 * 1024;

    private EmailReceipt() {}

    record Content(String text, List<Media> attachments) {}

    static Content read(byte[] bytes) {
        var text = new StringBuilder();
        var attachments = new ArrayList<Media>();
        try {
            var message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(bytes));
            if (!message.getAllHeaders().hasMoreElements()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an exported .eml message.");
            }
            collect(message, text, attachments, 0);
        } catch (IOException | MessagingException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read the exported email.");
        }
        if (text.toString().isBlank() && attachments.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This email has no readable body or supported attachment.");
        }
        return new Content(text.toString(), List.copyOf(attachments));
    }

    private static void collect(Part part, StringBuilder text, List<Media> attachments, int depth)
        throws IOException, MessagingException {
        if (depth > 8) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This email has too many nested parts.");
        if (part.isMimeType("multipart/*")) {
            Multipart parts = (Multipart) part.getContent();
            if (parts.getCount() > 40) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This email has too many parts.");
            }
            if (part.isMimeType("multipart/alternative")) {
                for (int i = 0; i < parts.getCount(); i++) {
                    if (parts.getBodyPart(i).isMimeType("text/plain")) {
                        collect(parts.getBodyPart(i), text, attachments, depth + 1);
                        return;
                    }
                }
                if (parts.getCount() > 0) collect(parts.getBodyPart(parts.getCount() - 1), text, attachments, depth + 1);
                return;
            }
            for (int i = 0; i < parts.getCount(); i++) collect(parts.getBodyPart(i), text, attachments, depth + 1);
        } else if (part.isMimeType("message/rfc822") && part.getContent() instanceof Part forwarded) {
            collect(forwarded, text, attachments, depth + 1);
        } else if (part.isMimeType("text/plain") || part.isMimeType("text/html")) {
            String body = String.valueOf(part.getContent());
            if (body.length() > 100_000 - text.length() - 1) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "This email body is too long.");
            }
            text.append(body).append('\n');
        } else if (part.isMimeType("application/pdf") || part.isMimeType("image/*")
            || part.isMimeType("application/octet-stream")) {
            byte[] data;
            try (var input = part.getInputStream()) {
                data = input.readNBytes(MAX_ATTACHMENT_BYTES + 1);
            }
            String mime = switch (FileMagic.valueOf(data)) {
                case PDF -> "application/pdf";
                case PNG -> "image/png";
                case JPEG -> "image/jpeg";
                default -> isWebp(data) ? "image/webp" : null;
            };
            if (mime != null) {
                if (attachments.size() >= 8 || data.length > MAX_ATTACHMENT_BYTES) {
                    throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "This email has too many or oversized attachments.");
                }
                attachments.add(new Media(MimeTypeUtils.parseMimeType(mime), new ByteArrayResource(data)));
            }
        }
    }

    static boolean isWebp(byte[] data) {
        return data.length >= 12
            && new String(data, 0, 4, StandardCharsets.US_ASCII).equals("RIFF")
            && new String(data, 8, 4, StandardCharsets.US_ASCII).equals("WEBP");
    }
}
