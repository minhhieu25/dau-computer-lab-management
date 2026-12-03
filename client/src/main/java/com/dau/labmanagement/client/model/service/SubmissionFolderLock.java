package com.dau.labmanagement.client.model.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.UserPrincipal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Temporarily denies write and delete operations on a Windows submission folder. */
public final class SubmissionFolderLock implements AutoCloseable {

    private static final Set<AclEntryPermission> WRITE_PERMISSIONS = Set.of(
            AclEntryPermission.WRITE_DATA,
            AclEntryPermission.APPEND_DATA,
            AclEntryPermission.WRITE_NAMED_ATTRS,
            AclEntryPermission.WRITE_ATTRIBUTES,
            AclEntryPermission.DELETE,
            AclEntryPermission.DELETE_CHILD);

    private final Map<Path, List<AclEntry>> originalAcls;
    private boolean closed;

    private SubmissionFolderLock(Map<Path, List<AclEntry>> originalAcls) {
        this.originalAcls = originalAcls;
    }

    public static SubmissionFolderLock acquire(Path folder) throws IOException {
        try {
            return acquireOnWindows(folder);
        } catch (SecurityException exception) {
            throw new IOException("Không đủ quyền để khóa thư mục NopBai.", exception);
        }
    }

    private static SubmissionFolderLock acquireOnWindows(Path folder) throws IOException {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows")) {
            throw new IOException("Khóa thư mục thu bài bằng ACL chỉ hỗ trợ Windows.");
        }
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Không tìm thấy thư mục NopBai: " + folder);
        }

        List<Path> paths;
        try (Stream<Path> entries = Files.walk(folder)) {
            paths = entries.sorted(Comparator.comparingInt(Path::getNameCount)).toList();
        }
        if (paths.stream().anyMatch(Files::isSymbolicLink)) {
            throw new IOException("Thư mục NopBai không được chứa symbolic link.");
        }

        Map<Path, List<AclEntry>> originalAcls = new LinkedHashMap<>();
        Map<Path, List<AclEntry>> lockedAcls = new LinkedHashMap<>();
        for (Path path : paths) {
            AclFileAttributeView view = aclView(path);
            List<AclEntry> original = List.copyOf(view.getAcl());
            originalAcls.put(path, original);

            UserPrincipal owner = Files.getOwner(path, LinkOption.NOFOLLOW_LINKS);
            EnumSet<AclEntryFlag> flags = EnumSet.noneOf(AclEntryFlag.class);
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                flags.add(AclEntryFlag.FILE_INHERIT);
                flags.add(AclEntryFlag.DIRECTORY_INHERIT);
            }
            Set<UserPrincipal> principals = new LinkedHashSet<>();
            original.forEach(entry -> principals.add(entry.principal()));
            principals.add(owner);
            List<AclEntry> locked = new ArrayList<>();
            for (UserPrincipal principal : principals) {
                locked.add(AclEntry.newBuilder()
                        .setType(AclEntryType.DENY)
                        .setPrincipal(principal)
                        .setPermissions(WRITE_PERMISSIONS)
                        .setFlags(flags)
                        .build());
            }
            locked.addAll(original);
            lockedAcls.put(path, List.copyOf(locked));
        }

        List<Path> modified = new ArrayList<>();
        try {
            for (Map.Entry<Path, List<AclEntry>> entry : lockedAcls.entrySet()) {
                modified.add(entry.getKey());
                aclView(entry.getKey()).setAcl(entry.getValue());
            }
        } catch (IOException | SecurityException exception) {
            IOException restoreFailure = restore(originalAcls, modified);
            IOException lockFailure = exception instanceof IOException ioException
                    ? ioException
                    : new IOException("Access denied while locking NopBai.", exception);
            if (restoreFailure != null) {
                lockFailure.addSuppressed(restoreFailure);
            }
            throw lockFailure;
        }
        return new SubmissionFolderLock(originalAcls);
    }

    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        IOException failure = restore(originalAcls, new ArrayList<>(originalAcls.keySet()));
        if (failure != null) {
            throw failure;
        }
        closed = true;
    }

    private static AclFileAttributeView aclView(Path path) throws IOException {
        AclFileAttributeView view = Files.getFileAttributeView(
                path, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (view == null) {
            throw new IOException("Windows ACL is unavailable for " + path);
        }
        return view;
    }

    private static IOException restore(Map<Path, List<AclEntry>> acls, List<Path> paths) {
        IOException failure = null;
        for (int index = paths.size() - 1; index >= 0; index--) {
            Path path = paths.get(index);
            try {
                aclView(path).setAcl(acls.get(path));
            } catch (IOException | SecurityException exception) {
                if (failure == null) {
                    failure = new IOException("Could not restore NopBai folder permissions.");
                }
                failure.addSuppressed(exception);
            }
        }
        return failure;
    }
}
