package com.drrestore.app.domain.repository

import com.drrestore.app.domain.model.AccessSnapshot

interface PermissionRepository {
    fun currentAccess(): AccessSnapshot
    fun hasAllFilesAccess(): Boolean
}
