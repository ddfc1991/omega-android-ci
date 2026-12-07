package com.openminis.app.sandbox

/**
 * [T-native-offload-bind] The `/usr/local/bin/<handler>` stub every offload CLI
 * resolves to on PATH.
 *
 * On the normal path the stub never runs: proot's native_offload extension
 * intercepts the execve and serves the command from the app. It runs only
 * when that did not happen - the app could not bind its offload socket (the
 * launcher then leaves `--native-offload` off), or the offload call failed.
 * It used to be `exit 0`, so a broken offload looked like a successful
 * command with no output; now it says what is wrong and exits non-zero.
 *
 * [omegabot 1.0.12] The script now documents itself, so `cat` of the file
 * says what actually runs: which in-app handler class serves the command,
 * how the interception works, the exit-code contract and where the manifest
 * (/etc/omega/wrappers.json) and the app's own audit copy live.
 */
internal object HandlerStub {
    /** What every earlier build wrote; upgraded in place on boot. */
    const val LEGACY_CONTENT = "#!/bin/sh\nexit 0\n"

    /** sysexits EX_UNAVAILABLE. */
    const val EXIT_UNAVAILABLE = 69

    /** First comment line of the 1.0.12+ wrapper; marks a file as ours (upgraded in place). */
    const val MARK = "# Omega CLI wrapper:"

    /** The 1.0.4–1.0.11 stub (no comments), also upgraded in place. */
    fun content111(name: String): String =
        "#!/bin/sh\n" +
            "echo \"$name: unavailable - Omega could not start its native offload service. " +
            "Restart the Omega app and try again.\" >&2\n" +
            "exit $EXIT_UNAVAILABLE\n"

    fun content(name: String, impl: String = com.omegabot.core.OmegaWrappers.handlerClass(name)): String =
        "#!/bin/sh\n" +
            "$MARK $name\n" +
            "#\n" +
            "# This command is served INSIDE the Omega app, not by this script: PRoot's native_offload\n" +
            "# extension intercepts execve() of /usr/local/bin/$name and hands argv, env and cwd to the\n" +
            "# Android handler $impl\n" +
            "# over an abstract unix socket; its output is printed as this command's stdout.\n" +
            "# The lines below run only when that in-app service is unreachable.\n" +
            "#\n" +
            "# Exit codes: 0 ok, 1 error (JSON \"ok\": false), 2 bad arguments, 4 not found, 69 unavailable,\n" +
            "#             77 permission denied / turned off, 124 timeout, 127 unknown command.\n" +
            "# Manifest: /etc/omega/wrappers.json (sha256 of every wrapper) - sources: /root/.omega/self - `omega wrappers`\n" +
            "echo \"$name: unavailable - Omega could not start its native offload service. " +
            "Restart the Omega app and try again.\" >&2\n" +
            "exit $EXIT_UNAVAILABLE\n"

    /** True for any stub an Omega build wrote (so it may be rewritten); a file the user replaced is left alone. */
    fun isOurs(name: String, have: String?): Boolean =
        have == null || have == LEGACY_CONTENT || have == content111(name) || have.lineSequence().drop(1).firstOrNull()?.startsWith(MARK) == true
}
