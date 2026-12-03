package com.consultai.project;

import com.consultai.common.AppException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ZipArchiveExtractorTest {

    private final ProjectPathSandbox sandbox = new ProjectPathSandbox();

    @Test
    void extractsValidZipSafely(@TempDir Path temp) throws Exception {
        Path zip = temp.resolve("valid.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            writeEntry(zos, "src/Main.java", "public class Main {}".getBytes(StandardCharsets.UTF_8));
            writeEntry(zos, "README.md", "# Demo\n".getBytes(StandardCharsets.UTF_8));
        }

        Path targetDir = temp.resolve("extracted");
        ZipArchiveExtractor extractor = new ZipArchiveExtractor(1024 * 1024, 100, sandbox);
        extractor.extractSafely(zip, targetDir);

        assertThat(targetDir.resolve("src/Main.java")).exists();
        assertThat(Files.readString(targetDir.resolve("README.md"))).contains("# Demo");
    }

    @Test
    void rejectsZipSlipWithZeroFilesWritten(@TempDir Path temp) throws Exception {
        Path zip = temp.resolve("slip.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            writeEntry(zos, "good.txt", "ok".getBytes(StandardCharsets.UTF_8));
            writeEntry(zos, "../escaped.txt", "evil".getBytes(StandardCharsets.UTF_8));
        }

        Path targetDir = temp.resolve("out");
        ZipArchiveExtractor extractor = new ZipArchiveExtractor(1024 * 1024, 100, sandbox);

        assertThatThrownBy(() -> extractor.extractSafely(zip, targetDir))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("ZIP_PATH_TRAVERSAL");
        assertThat(targetDir).doesNotExist();
        assertThat(temp.resolve("escaped.txt")).doesNotExist();
    }

    @Test
    void rejectsUnixSymlinkEntriesWithZeroFilesWritten(@TempDir Path temp) throws Exception {
        Path zip = temp.resolve("symlink.zip");
        byte[] rawZip = buildRawSingleEntryZip("link.txt", "/etc/passwd".getBytes(StandardCharsets.UTF_8),
                (3 << 8) | 20, (0120777 << 16));
        Files.write(zip, rawZip);

        Path targetDir = temp.resolve("out-sym");
        ZipArchiveExtractor extractor = new ZipArchiveExtractor(1024 * 1024, 100, sandbox);

        assertThatThrownBy(() -> extractor.extractSafely(zip, targetDir))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("ZIP_SYMLINK_REJECTED");
        assertThat(targetDir).doesNotExist();
    }

    @Test
    void rejectsSizeAndEntryCountBombsWithZeroLeftoverFiles(@TempDir Path temp) throws Exception {
        Path bigZip = temp.resolve("big.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(bigZip))) {
            writeEntry(zos, "payload.txt", "a".repeat(250).getBytes(StandardCharsets.UTF_8));
        }

        Path targetBig = temp.resolve("out-big");
        ZipArchiveExtractor smallCap = new ZipArchiveExtractor(100, 50, sandbox);
        assertThatThrownBy(() -> smallCap.extractSafely(bigZip, targetBig))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("ZIP_BOMB_DETECTED");
        assertThat(targetBig).doesNotExist();

        Path manyZip = temp.resolve("many.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(manyZip))) {
            writeEntry(zos, "a.txt", "1".getBytes(StandardCharsets.UTF_8));
            writeEntry(zos, "b.txt", "2".getBytes(StandardCharsets.UTF_8));
            writeEntry(zos, "c.txt", "3".getBytes(StandardCharsets.UTF_8));
        }
        Path targetMany = temp.resolve("out-many");
        ZipArchiveExtractor twoEntryCap = new ZipArchiveExtractor(1024 * 1024, 2, sandbox);
        assertThatThrownBy(() -> twoEntryCap.extractSafely(manyZip, targetMany))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("ZIP_TOO_MANY_ENTRIES");
        assertThat(targetMany).doesNotExist();
    }

    private void writeEntry(ZipOutputStream zos, String name, byte[] data) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(data);
        zos.closeEntry();
    }

    private byte[] buildRawSingleEntryZip(String name, byte[] content, int versionMadeBy, int externalAttr) {
        byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        CRC32 crc = new CRC32();
        crc.update(content);
        int crcVal = (int) crc.getValue();

        ByteBuffer lfh = ByteBuffer.allocate(30 + nameBytes.length).order(ByteOrder.LITTLE_ENDIAN);
        lfh.putInt(0x04034b50);
        lfh.putShort((short) 20);
        lfh.putShort((short) 0);
        lfh.putShort((short) 0);
        lfh.putShort((short) 0);
        lfh.putShort((short) 0);
        lfh.putInt(crcVal);
        lfh.putInt(content.length);
        lfh.putInt(content.length);
        lfh.putShort((short) nameBytes.length);
        lfh.putShort((short) 0);
        lfh.put(nameBytes);

        int cdOffset = 30 + nameBytes.length + content.length;
        ByteBuffer cdh = ByteBuffer.allocate(46 + nameBytes.length).order(ByteOrder.LITTLE_ENDIAN);
        cdh.putInt(0x02014b50);
        cdh.putShort((short) versionMadeBy);
        cdh.putShort((short) 20);
        cdh.putShort((short) 0);
        cdh.putShort((short) 0);
        cdh.putShort((short) 0);
        cdh.putShort((short) 0);
        cdh.putInt(crcVal);
        cdh.putInt(content.length);
        cdh.putInt(content.length);
        cdh.putShort((short) nameBytes.length);
        cdh.putShort((short) 0);
        cdh.putShort((short) 0);
        cdh.putShort((short) 0);
        cdh.putShort((short) 0);
        cdh.putInt(externalAttr);
        cdh.putInt(0);
        cdh.put(nameBytes);

        ByteBuffer eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
        eocd.putInt(0x06054b50);
        eocd.putShort((short) 0);
        eocd.putShort((short) 0);
        eocd.putShort((short) 1);
        eocd.putShort((short) 1);
        eocd.putInt(cdh.capacity());
        eocd.putInt(cdOffset);
        eocd.putShort((short) 0);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(lfh.array());
        out.writeBytes(content);
        out.writeBytes(cdh.array());
        out.writeBytes(eocd.array());
        return out.toByteArray();
    }
}
