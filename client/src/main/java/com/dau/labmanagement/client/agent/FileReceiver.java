package com.dau.labmanagement.client.agent;

import com.dau.labmanagement.client.config.StudentDocumentPaths;
import com.dau.labmanagement.client.model.net.TcpClient;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.FileBeginMessage;
import com.dau.labmanagement.shared.protocol.message.FileEndMessage;
import com.dau.labmanagement.shared.protocol.message.FileTransferResultMessage;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.Function;

/** Receives one bounded file body and stores it in the authenticated student's DeBai folder. */
public final class FileReceiver {

    private static final int BUFFER_SIZE = 64 * 1024;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final Function<String, Path> directoryResolver;

    public FileReceiver() {
        this(StudentDocumentPaths::deBaiDirectory);
    }

    FileReceiver(Function<String, Path> directoryResolver) {
        this.directoryResolver = Objects.requireNonNull(directoryResolver, "directoryResolver");
    }

    /**
     * Receives exactly the declared file size, validates its terminator and digest,
     * and commits the temporary file without replacing an existing file.
     *
     * @param client the active TCP connection
     * @param begin the metadata frame
     * @param studentId the MSSV authenticated on this connection
     * @return the result to send to the Server
     * @throws IOException if the TCP stream is truncated or its frame sequence is invalid
     */
    public FileTransferResultMessage receive(
            TcpClient client, FileBeginMessage begin, String studentId) throws IOException {
        validateTransfer(begin);
        Path temporaryFile = null;
        Path destination = null;
        IOException storageFailure = null;
        boolean committed = false;

        try {
            try {
                Path directory = directoryResolver.apply(studentId);
                Files.createDirectories(directory);
                destination = resolveDestination(directory, begin.fileName());
                if (Files.exists(destination)) {
                    storageFailure = new IOException(
                            "File cùng tên đã tồn tại; không ghi đè.");
                } else {
                    temporaryFile = Files.createTempFile(directory, ".sc010-", ".part");
                }
            } catch (IllegalArgumentException exception) {
                storageFailure = new IOException("Tên file hoặc đường dẫn không hợp lệ.", exception);
            } catch (IOException exception) {
                storageFailure = exception;
            }

            MessageDigest digest = sha256();
            storageFailure = readBody(client.socket().getInputStream(), begin.fileSizeBytes(),
                    digest, temporaryFile, storageFailure);

            ProtocolFrame endFrame = TcpFrameCodec.read(client.socket().getInputStream());
            if (endFrame == null || endFrame.type() != MessageType.FILE_END
                    || endFrame.version() != ProtocolVersion.CURRENT) {
                throw new IOException("Expected FILE_END after the file body");
            }
            FileEndMessage end = TcpFrameCodec.payloadAs(endFrame, FileEndMessage.class);
            if (!begin.transferId().equals(end.transferId())) {
                throw new IOException("FILE_END transfer ID does not match FILE_BEGIN");
            }

            String actualDigest = HexFormat.of().formatHex(digest.digest());
            if (!actualDigest.equals(end.sha256())) {
                storageFailure = new IOException("Checksum file không khớp.");
            }
            if (storageFailure != null) {
                return rejected(begin.transferId(), storageFailure);
            }

            try {
                Files.move(temporaryFile, destination);
                committed = true;
                return new FileTransferResultMessage(begin.transferId(), true, null);
            } catch (FileAlreadyExistsException exception) {
                return rejected(begin.transferId(),
                        new IOException("File cùng tên đã tồn tại; không ghi đè.", exception));
            } catch (IOException exception) {
                return rejected(begin.transferId(),
                        new IOException("Không thể lưu file vào thư mục DeBai.", exception));
            }
        } finally {
            if (!committed && temporaryFile != null) {
                Files.deleteIfExists(temporaryFile);
            }
        }
    }

    private static Path resolveDestination(Path directory, String fileName) {
        if (fileName == null || fileName.isBlank()
                || fileName.contains("/") || fileName.contains("\\")
                || fileName.endsWith(".") || fileName.endsWith(" ")
                || fileName.matches(".*[<>:\"|?*\\p{Cntrl}].*")
                || isReservedWindowsName(fileName)) {
            throw new IllegalArgumentException("Invalid file name");
        }

        try {
            Path name = Path.of(fileName);
            Path normalizedDirectory = directory.toAbsolutePath().normalize();
            Path target = normalizedDirectory.resolve(name).normalize();
            if (name.isAbsolute() || name.getNameCount() != 1
                    || ".".equals(fileName) || "..".equals(fileName)
                    || !normalizedDirectory.equals(target.getParent())) {
                throw new IllegalArgumentException("Invalid file path");
            }
            return target;
        } catch (InvalidPathException exception) {
            throw new IllegalArgumentException("Invalid file path", exception);
        }
    }

    private static boolean isReservedWindowsName(String fileName) {
        String baseName = fileName.substring(0, fileName.indexOf('.') < 0
                ? fileName.length() : fileName.indexOf('.'));
        return baseName.matches("(?i)CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]");
    }

    private static void validateTransfer(FileBeginMessage begin) throws IOException {
        if (begin == null || begin.transferId() == null || begin.transferId().isBlank()
                || begin.fileSizeBytes() < 0) {
            throw new IOException("Invalid FILE_BEGIN metadata");
        }
    }

    private static IOException readBody(
            InputStream input,
            long fileSize,
            MessageDigest digest,
            Path temporaryFile,
            IOException initialStorageFailure) throws IOException {
        OutputStream output = null;
        IOException storageFailure = initialStorageFailure;
        if (temporaryFile != null) {
            try {
                output = Files.newOutputStream(temporaryFile);
            } catch (IOException exception) {
                storageFailure = exception;
            }
        }

        byte[] buffer = new byte[BUFFER_SIZE];
        long remaining = fileSize;
        try {
            while (remaining > 0) {
                int count = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (count < 0) {
                    throw new IOException("File body ended before the declared size");
                }
                digest.update(buffer, 0, count);
                if (output != null) {
                    try {
                        output.write(buffer, 0, count);
                    } catch (IOException exception) {
                        storageFailure = exception;
                        storageFailure = closeOutput(output, storageFailure);
                        output = null;
                    }
                }
                remaining -= count;
            }
        } finally {
            if (output != null) {
                storageFailure = closeOutput(output, storageFailure);
            }
        }
        return storageFailure;
    }

    private static IOException closeOutput(OutputStream output, IOException failure) {
        try {
            output.close();
        } catch (IOException exception) {
            if (failure == null) {
                return exception;
            }
            failure.addSuppressed(exception);
        }
        return failure;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private static FileTransferResultMessage rejected(
            String transferId, IOException failure) {
        return new FileTransferResultMessage(transferId, false, failure.getMessage());
    }

}
