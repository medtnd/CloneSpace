package com.clonespace.app.data.model

enum class ProfileType(val displayName: String, val badge: String) {
    OWNER_SYSTEM("System Owner (Main)", "Owner"),
    MANAGED_WORK("Managed / Work Profile", "Work"),
    SECURE_FOLDER("Dossier sécurisé / Knox", "Sécurisé"),
    OEM_CLONE("Double messagerie / OEM Clone", "Double Msg"),
    SECONDARY("Standard Secondary User", "Secondary"),
    GUEST("Guest Profile", "Guest")
}

data class UserProfile(
    val id: Int,
    val name: String,
    val flags: Int,
    val type: ProfileType,
    val isRunning: Boolean,
    val isCurrent: Boolean = false
) {
    val isOwner: Boolean get() = id == 0

    /**
     * Strictly true ONLY for a Standard Secondary User (full.SECONDARY on AOSP/Pixel/Xiaomi,
     * or profile.CLONE on Samsung One UI where full.SECONDARY is locked to 0).
     * Always false for Owner (0), Work Profile (FLAG_MANAGED_PROFILE), Samsung Secure Folder
     * (Dossier sécurisé), Samsung Dual Messenger (Double messagerie), OEM Dual Apps, Private Space, and Guest.
     */
    val isStandardSecondaryUser: Boolean
        get() = type == ProfileType.SECONDARY && id > 0 && !isOwner

    /**
     * True for an existing Samsung Dual Messenger ("Double messagerie", UID 95) or OEM Dual/Clone Apps
     * container. Never eligible for destructive reset/deletion by CloneSpace, but eligible as an app
     * cloning target when already present on the device.
     */
    val isDualMessenger: Boolean
        get() = type == ProfileType.OEM_CLONE && id > 0 && !isOwner

    /**
     * Profiles eligible as cloning targets in the Cloner tab and Batch Clone dialog:
     * Standard Secondary User(s) and any existing Double Messagerie / OEM Clone space.
     */
    val isCloneTarget: Boolean
        get() = isStandardSecondaryUser || isDualMessenger

    /**
     * Friendly display label for UI presentation (turns raw Samsung internal names like "DUAL_APP"
     * into "Double messagerie").
     */
    val displayLabel: String
        get() = when {
            isDualMessenger && (
                name.isBlank() ||
                    name.equals("DUAL_APP", ignoreCase = true) ||
                    name.equals("dual_app", ignoreCase = true)
                ) -> "Double messagerie"
            else -> name
        }

    val isProfileOfOwner: Boolean
        get() = (flags and FLAG_PROFILE) != 0

    companion object {
        private const val FLAG_PRIMARY = 0x00000001
        private const val FLAG_ADMIN = 0x00000002
        private const val FLAG_GUEST = 0x00000004
        private const val FLAG_RESTRICTED = 0x00000008
        private const val FLAG_INITIALIZED = 0x00000010
        private const val FLAG_MANAGED_PROFILE = 0x00000020
        private const val FLAG_DISABLED = 0x00000040
        private const val FLAG_QUIET_MODE = 0x00000080
        private const val FLAG_EPHEMERAL = 0x00000100
        private const val FLAG_DEMO = 0x00000200
        private const val FLAG_FULL = 0x00000400
        private const val FLAG_SYSTEM = 0x00000800
        private const val FLAG_PROFILE = 0x00001000

        // Samsung Knox / Secure Folder & Dual Messenger specific OEM bit masks
        private const val FLAG_SAMSUNG_DUAL_APP = 0x20000000
        private const val FLAG_SAMSUNG_KNOX_CONTAINER = 0x00080000

        // Common OEM clone & container IDs:
        // - Samsung Dual Messenger ("Double messagerie"): 95 (range 95..99)
        // - Samsung Secure Folder ("Dossier sécurisé" / Knox): 150 (range 150..160, Knox 100..199)
        // - Huawei / Honor App Twin: 128
        // - Xiaomi / Oppo / Realme / OnePlus / Vivo Dual Apps: 999
        private const val OEM_DUAL_APP_USER_ID = 999
        private const val HUAWEI_APP_TWIN_USER_ID = 128

        fun resolveType(
            id: Int,
            name: String,
            flags: Int,
            userType: String? = null
        ): ProfileType {
            if (id == 0) return ProfileType.OWNER_SYSTEM

            val lowerName = name.lowercase()
            val lowerType = userType?.lowercase().orEmpty()

            // 1. Samsung Dual Messenger ("Double messagerie") & OEM Dual/Clone Apps
            if (id in 95..99 ||
                id == OEM_DUAL_APP_USER_ID ||
                id == HUAWEI_APP_TWIN_USER_ID ||
                (flags and FLAG_SAMSUNG_DUAL_APP) != 0 ||
                lowerType.contains("dual") ||
                lowerName.contains("dual") ||
                lowerName.contains("double messagerie") ||
                lowerName.contains("double_messagerie") ||
                lowerName.contains("messagerie") ||
                lowerName.contains("multiapp") ||
                lowerName.contains("multi_app") ||
                lowerName.contains("parallel") ||
                lowerName.contains("twin") ||
                lowerName.contains("xclone") ||
                lowerName.contains("app cloner")
            ) {
                return ProfileType.OEM_CLONE
            }

            // 2. Samsung Secure Folder ("Dossier sécurisé") / Knox Containers
            if (id in 100..199 ||
                (flags and FLAG_SAMSUNG_KNOX_CONTAINER) != 0 ||
                lowerType.contains("knox") ||
                lowerType.contains("secure") ||
                lowerName.contains("secure folder") ||
                lowerName.contains("secure_folder") ||
                lowerName.contains("securefolder") ||
                lowerName.contains("dossier sécurisé") ||
                lowerName.contains("dossier securise") ||
                lowerName.contains("sécurisé") ||
                lowerName.contains("securise") ||
                lowerName.contains("knox") ||
                lowerName.contains("carpeta segura") ||
                lowerName.contains("sicherer ordner") ||
                lowerName.contains("area personale") ||
                lowerName.contains("pasta segura") ||
                lowerName.contains("b2b")
            ) {
                return ProfileType.SECURE_FOLDER
            }

            // 3. Work Profile / Managed Profile / System Private Space
            // Note: Do NOT match FLAG_PROFILE (0x1000) or generic upper flag bits here, because Samsung One UI
            // uses android.os.usertype.profile.CLONE (or Android 15 profile.PRIVATE) for Standard Secondary User
            // since full.SECONDARY is locked to 0 on Galaxy phones.
            if ((flags and FLAG_MANAGED_PROFILE) != 0 ||
                lowerType.contains("profile.managed") ||
                lowerName.contains("work") ||
                lowerName.contains("profil pro") ||
                lowerName.contains("professionnel") ||
                lowerName.contains("managed") ||
                lowerName.contains("island") ||
                lowerName.contains("shelter") ||
                lowerName.contains("insular") ||
                lowerName.contains("private space") ||
                lowerName.contains("espace privé") ||
                lowerName.contains("espace prive")
            ) {
                return ProfileType.MANAGED_WORK
            }

            // 4. Guest / Restricted / Demo users
            if ((flags and FLAG_GUEST) != 0 ||
                (flags and FLAG_RESTRICTED) != 0 ||
                (flags and FLAG_DEMO) != 0 ||
                lowerType.contains("guest") ||
                lowerName.contains("guest") ||
                lowerName.contains("invité") ||
                lowerName.contains("invite")
            ) {
                return ProfileType.GUEST
            }

            // 5. Standard Secondary User (full.SECONDARY on AOSP/Pixel/Xiaomi, or profile.CLONE / profile.PRIVATE on Samsung)
            return ProfileType.SECONDARY
        }
    }
}
