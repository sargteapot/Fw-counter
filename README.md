# FW Counter

Offline native Android floating counting dashboard in the Ford Walls family. Separate from FW Clicker; package `nz.co.fordwalls.fwcounter`. Kotlin/Compose, JDK 17, SDK 35, Gradle 8.9. No network or runtime permissions.

Source foundation 0.1.0-alpha. Implemented in source: multiple signed integer counters, independently positioned bubbles, edit/lock, basic appearance editor, add counter/button, individual reset, manual values, bounded atomic undo, local versioned JSON persistence and recoverable menu. Multi-target operations and hardware key handling exist in the model; configuration, backup and advanced layout features remain pending. No verified build or APK yet. See docs/HANDOVER.md and docs/SIGNING.md.

Run `gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`. Debug APKs are not distributed. Never install a debug-signed APK as the permanent identity. Public releases require permanent app-specific key and independent certificate verification. FW Hub and the website must use the verified signed catalogue, not unverified APK links. Existing FW Clicker is unchanged.
