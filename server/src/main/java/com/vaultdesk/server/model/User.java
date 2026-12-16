package com.vaultdesk.server.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

public record User(
        int id,
        String username,
        @JsonIgnore String passwordHash,
        String fullName,
        String role,
        int active,
        String createdAt,
        String lastLogin,
        int deptId,
        String email
) {}