package com.mibot.shell;

/**
 * [omegabot 1.0.2] Entry class for the built-in phone helper.
 *
 * Every launch path (Shizuku, su, local adbd, the USB script) runs
 * {@code CLASSPATH=<base.apk> app_process /system/bin ... com.mibot.shell.HelperMain <pkg> <uid> <pin>}
 * ({@link com.mibot.core.shell.HelperHandoff#HELPER_CLASS}). The upstream fork merge removed
 * this class and left the real entry point in Kotlin
 * ({@code com.mibot.cap.phone.shell.HelperProcess.main}), so app_process died at once with
 * ClassNotFoundException, nothing ever called the handoff provider, and onboarding step 3 sat
 * on 「启动中…」 until its waits ran out. This trampoline restores the class name the command uses.
 */
public final class HelperMain {
    private HelperMain() {}

    public static void main(String[] args) {
        com.mibot.cap.phone.shell.HelperProcess.main(args);
    }
}
