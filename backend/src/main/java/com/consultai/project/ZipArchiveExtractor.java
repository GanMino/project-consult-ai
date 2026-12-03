package com.consultai.project;

import com.consultai.common.AppException;
import com.consultai.config.AppProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Two-pass Zip archive extractor preventing zip-slip traversal, symlink entries, and decompression bombs.
 */
@Component
public class ZipArchiveExtractor {

    private static final int BUFFER_SIZE = 8192;
    private static final int EOCD_SIGNATURE = 0x06054b50;
    private static final int CD_ENTRY_SIGNATURE = 0x02014b50;
    private static final int UNIX_CREATOR = 3;
    private static final int UNIX_FILE_TYPE_MASK = 0170000;
    private static final int UNIX_SYMLINK_MODE = 0120000;

    private final long maxUncompressedBytes;
    private final int maxEntries;
    private final ProjectPathSandbox sandbox;

    @Autowired
    public ZipArchiveExtractor(AppProperties properties, ProjectPathSandbox sandbox) {
        this(properties.getZipMaxUncompressedBytes(), properties.getZipMaxEntries(), sandbox);
    }

    public ZipArchiveExtractor(long maxUncompressedBytes, int maxEntries, ProjectPathSandbox sandbox) {
        this.maxUncompressedBytes = maxUncompressedBytes;
        this.maxEntries = maxEntries;
        this.sandbox = sandbox;
    }

    public void extractSafely(Path zipFilePath, Path targetDir) {
        if (zipFilePath == null || !Files.isRegularFile(zipFilePath)) {
            throw AppException.badRequest("INVALID_ZIP", "上传的 Zip 文件不存在");
        }
        Path normalizedTarget = targetDir.toAbsolutePath().normalize();

        // Pass 1: Read-only validation (Central Directory symlink scan + entry names/counts/declared size)
        validateCentralDirectorySymlinks(zipFilePath);
        validateEntriesPassOne(zipFilePath, normalizedTarget);

        // Pass 2: Extract entries with live byte count check against forged entry sizes
        try {
            Files.createDirectories(normalizedTarget);
            extractEntriesPassTwo(zipFilePath, normalizedTarget);
        } catch (AppException ex) {
            cleanupTargetQuietly(normalizedTarget);
            throw ex;
        } catch (IOException ex) {
            cleanupTargetQuietly(normalizedTarget);
            throw AppException.badRequest("ZIP_EXTRACT_FAILED", "解压 Zip 文件失败: " + ex.getMessage());
        }
    }

    private void validateEntriesPassOne(Path zipFilePath, Path normalizedTarget) {
        int entryCount = 0;
        long declaredBytes = 0L;

        try (ZipFile zipFile = new ZipFile(zipFilePath.toFile(), StandardCharsets.UTF_8)) {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                entryCount++;
                if (entryCount > maxEntries) {
                    throw AppException.badRequest(
                            "ZIP_TOO_MANY_ENTRIES",
                            "Zip 条目数超过上限（最多 " + maxEntries + " 项）"
                    );
                }

                resolveSafeTargetPath(normalizedTarget, entry.getName());

                long size = entry.getSize();
                if (size > 0) {
                    if (size > maxUncompressedBytes || declaredBytes > maxUncompressedBytes - size) {
                        throw AppException.badRequest(
                                "ZIP_BOMB_DETECTED",
                                "Zip 解压后总大小超过限制（最大 " + maxUncompressedBytes + " 字节）"
                        );
                    }
                    declaredBytes += size;
                }
            }
        } catch (AppException ex) {
            throw ex;
        } catch (Exception ex) {
            throw AppException.badRequest("INVALID_ZIP", "无法读取 Zip 压缩包: " + ex.getMessage());
        }
    }

    private void extractEntriesPassTwo(Path zipFilePath, Path normalizedTarget) throws IOException {
        long actualTotalBytes = 0L;
        byte[] buffer = new byte[BUFFER_SIZE];

        try (ZipFile zipFile = new ZipFile(zipFilePath.toFile(), StandardCharsets.UTF_8)) {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                Path destPath = resolveSafeTargetPath(normalizedTarget, entry.getName());

                if (entry.isDirectory()) {
                    Files.createDirectories(destPath);
                    continue;
                }

                Path parent = destPath.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }

                try (InputStream in = zipFile.getInputStream(entry);
                     OutputStream out = Files.newOutputStream(destPath)) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        actualTotalBytes += read;
                        if (actualTotalBytes > maxUncompressedBytes) {
                            throw AppException.badRequest(
                                    "ZIP_BOMB_DETECTED",
                                    "Zip 实际解压内容超过大小上限，已中止"
                            );
                        }
                        out.write(buffer, 0, read);
                    }
                }
            }
        }
    }

    private Path resolveSafeTargetPath(Path normalizedTarget, String rawName) {
        if (rawName == null || rawName.isBlank() || rawName.indexOf('\0') >= 0) {
            throw AppException.badRequest("ZIP_PATH_TRAVERSAL", "Zip 条目名称非法");
        }
        String unified = rawName.replace('\\', '/');
        if (unified.startsWith("/") || (unified.length() >= 2 && unified.charAt(1) == ':')) {
            throw AppException.badRequest("ZIP_PATH_TRAVERSAL", "Zip 包含绝对路径条目，已拒绝: " + rawName);
        }
        for (String segment : unified.split("/")) {
            if ("..".equals(segment)) {
                throw AppException.badRequest("ZIP_PATH_TRAVERSAL", "Zip 包含越界路径条目，已拒绝: " + rawName);
            }
        }
        Path resolved = normalizedTarget.resolve(unified).normalize();
        if (!resolved.startsWith(normalizedTarget)) {
            throw AppException.badRequest("ZIP_PATH_TRAVERSAL", "Zip 条目路径越界，已拒绝: " + rawName);
        }
        return resolved;
    }

    private void validateCentralDirectorySymlinks(Path zipFilePath) {
        try (RandomAccessFile raf = new RandomAccessFile(zipFilePath.toFile(), "r")) {
            long fileLen = raf.length();
            if (fileLen < 22) {
                throw AppException.badRequest("INVALID_ZIP", "Zip 文件格式无效");
            }

            long eocdOffset = findEocdOffset(raf, fileLen);
            if (eocdOffset < 0) {
                throw AppException.badRequest("INVALID_ZIP", "未找到 Zip 中央目录索引");
            }

            byte[] eocd = new byte[22];
            raf.seek(eocdOffset);
            raf.readFully(eocd);
            ByteBuffer eocdBuf = ByteBuffer.wrap(eocd).order(ByteOrder.LITTLE_ENDIAN);
            int totalEntries = Short.toUnsignedInt(eocdBuf.getShort(10));
            long cdSize = Integer.toUnsignedLong(eocdBuf.getInt(12));
            long cdOffset = Integer.toUnsignedLong(eocdBuf.getInt(16));

            if (totalEntries > maxEntries) {
                throw AppException.badRequest(
                        "ZIP_TOO_MANY_ENTRIES",
                        "Zip 条目数超过上限（最多 " + maxEntries + " 项）"
                );
            }

            if (cdOffset == 0xFFFFFFFFL || cdOffset + cdSize > fileLen) {
                return;
            }

            raf.seek(cdOffset);
            long consumed = 0L;
            byte[] header = new byte[46];
            while (consumed < cdSize && raf.getFilePointer() + 46 <= fileLen) {
                raf.readFully(header);
                ByteBuffer cdBuf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                int sig = cdBuf.getInt(0);
                if (sig != CD_ENTRY_SIGNATURE) {
                    break;
                }
                int versionMadeBy = Short.toUnsignedInt(cdBuf.getShort(4));
                int nameLen = Short.toUnsignedInt(cdBuf.getShort(28));
                int extraLen = Short.toUnsignedInt(cdBuf.getShort(30));
                int commentLen = Short.toUnsignedInt(cdBuf.getShort(32));
                int externalAttr = cdBuf.getInt(38);

                int creatorSystem = (versionMadeBy >>> 8) & 0xFF;
                int unixMode = (externalAttr >>> 16) & UNIX_FILE_TYPE_MASK;
                if (creatorSystem == UNIX_CREATOR && unixMode == UNIX_SYMLINK_MODE) {
                    byte[] nameBytes = new byte[nameLen];
                    raf.readFully(nameBytes);
                    String entryName = new String(nameBytes, StandardCharsets.UTF_8);
                    throw AppException.badRequest(
                            "ZIP_SYMLINK_REJECTED",
                            "Zip 包含符号链接条目，已拒绝: " + entryName
                    );
                }

                int skip = nameLen + extraLen + commentLen;
                raf.seek(raf.getFilePointer() + skip);
                consumed += 46L + skip;
            }
        } catch (AppException ex) {
            throw ex;
        } catch (IOException ex) {
            throw AppException.badRequest("INVALID_ZIP", "扫描 Zip 中央目录失败: " + ex.getMessage());
        }
    }

    private long findEocdOffset(RandomAccessFile raf, long fileLen) throws IOException {
        long minOffset = Math.max(0L, fileLen - 22L - 65535L);
        int windowSize = (int) (fileLen - minOffset);
        byte[] window = new byte[windowSize];
        raf.seek(minOffset);
        raf.readFully(window);

        for (int i = windowSize - 22; i >= 0; i--) {
            if (window[i] == 0x50
                    && window[i + 1] == 0x4b
                    && window[i + 2] == 0x05
                    && window[i + 3] == 0x06) {
                int commentLen = Short.toUnsignedInt(
                        ByteBuffer.wrap(window, i + 20, 2).order(ByteOrder.LITTLE_ENDIAN).getShort()
                );
                if (i + 22 + commentLen == windowSize) {
                    return minOffset + i;
                }
            }
        }
        return -1L;
    }

    private void cleanupTargetQuietly(Path targetDir) {
        try {
            if (targetDir.getParent() != null) {
                sandbox.deleteDirectorySafely(targetDir.getParent(), targetDir);
            }
        } catch (Exception ignored) {
        }
    }
}
