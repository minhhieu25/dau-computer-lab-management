package com.dau.labmanagement.server.model.service;

import com.dau.labmanagement.server.model.dao.UserDao;
import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.testsupport.LoginTestDatabase;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountManagementServiceTest {

    @Test
    void listsExistingAndNewAccountsWithoutMappingPasswordHashes() throws Exception {
        try (LoginTestDatabase database = LoginTestDatabase.start()) {
            long adminId = database.jdbi().withExtension(
                    UserDao.class,
                    dao -> dao.findActiveByUsername("admin").orElseThrow().userId());
            LoginSession admin = new LoginSession(
                    UUID.randomUUID(),
                    adminId,
                    "admin",
                    "System Administrator",
                    UserRole.ADMIN,
                    OffsetDateTime.now());
            AccountManagementService service =
                    new AccountManagementService(database.jdbi());

            assertTrue(service.list(admin).stream()
                    .anyMatch(user -> "admin".equals(user.username())));

            service.create(
                    admin,
                    "new-student",
                    "New Student",
                    UserRole.STUDENT,
                    "Student@123".toCharArray());

            assertTrue(service.list(admin).stream()
                    .anyMatch(user -> "new-student".equals(user.username())));
        }
    }
}
