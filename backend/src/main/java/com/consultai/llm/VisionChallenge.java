package com.consultai.llm;

import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

/** The expected sequence is chosen afresh and is present only in the pixels sent to the provider. */
record VisionChallenge(String expected, UserMessage message) {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Color[] COLORS = { Color.RED, new Color(0, 155, 0), Color.BLUE, Color.YELLOW };

    static VisionChallenge create() throws IOException {
        BufferedImage image = new BufferedImage(320, 72, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        var expected = new StringBuilder();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, 320, 72);
            for (int i = 0; i < 5; i++) {
                int color = RANDOM.nextInt(COLORS.length);
                expected.append("RGBY".charAt(color));
                graphics.setColor(COLORS[color]);
                graphics.fillRect(4 + i * 64, 8, 56, 56);
            }
        } finally {
            graphics.dispose();
        }
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        return new VisionChallenge(expected.toString(), UserMessage.from(
                TextContent.from("Read the five colored squares from left to right. Reply with exactly five letters: R=red, G=green, B=blue, Y=yellow."),
                ImageContent.from(Base64.getEncoder().encodeToString(bytes.toByteArray()), "image/png")));
    }

    boolean matches(String reply) {
        return reply != null && expected.equals(reply.trim().replaceAll("\\s+", "").toUpperCase(Locale.ROOT));
    }
}
