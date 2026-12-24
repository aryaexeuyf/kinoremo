
    private var lockWatchdogOn = false
    private val lockWatchdogRunnable = object : Runnable {
        override fun run() {
            if (!lockWatchdogOn) return
            try {
                val active = try {
                    getSharedPreferences("kinoremo_extra", MODE_PRIVATE).getBoolean("lock_active", false)
                } catch (_: Exception) { false }
                if (!active) { lockWatchdogOn = false; return }
                val pkg = rootInActiveWindow?.packageName?.toString().orEmpty()
                val self = packageName
                if (pkg.isNotEmpty() && pkg != self &&
                    !pkg.contains("systemui") && !pkg.contains("permissioncontroller") &&
                    !pkg.contains("packageinstaller")) {
                    try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: Exception) {}
                    main.postDelayed({ try { ExtraControl.restoreLockIfNeeded() } catch (_: Exception) {} }, 80)
                    main.postDelayed({ try { ExtraControl.restoreLockIfNeeded() } catch (_: Exception) {} }, 220)
                } else {
                    try { ExtraControl.restoreLockIfNeeded() } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
            if (lockWatchdogOn) main.postDelayed(this, 280)
        }
    }
    fun startLockWatchdog() {
        lockWatchdogOn = true
        main.removeCallbacks(lockWatchdogRunnable)
        main.post(lockWatchdogRunnable)
    }
    fun stopLockWatchdog() {
        lockWatchdogOn = false
        main.removeCallbacks(lockWatchdogRunnable)
    }
