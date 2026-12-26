// This file is part of IBC.
// Copyright (C) 2004 Steven M. Kearns (skearns23@yahoo.com )
// Copyright (C) 2004 - 2025 Richard L King (rlking@aultan.com)
// For conditions of distribution and use, see copyright notice in COPYING.txt

// IBC is free software: you can redistribute it and/or modify
// it under the terms of the GNU General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.

// IBC is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
// GNU General Public License for more details.

// You should have received a copy of the GNU General Public License
// along with IBC.  If not, see <http://www.gnu.org/licenses/>.

package ibcalpha.ibc;

import java.awt.Window;
import java.beans.PropertyChangeListener;

/**
 * The contract with a launcher that starts this JVM directly instead of through the scripts.
 *
 * The launcher validates and selects every value here before spawning, so IBC only consumes them:
 * no defaulting, no reinterpretation, no logging. With the mode variable absent IBC behaves exactly
 * as it always has, which is what keeps the stock scripts working.
 */
final class NativeLaunch {

    private static final String MODE_VARIABLE = "IBC_LAUNCHER_MODE";
    private static final String NATIVE_MODE = "native";
    private static final String USER_ID_VARIABLE = "IBC_USER_ID";
    private static final String PASSWORD_VARIABLE = "IBC_PASSWORD";

    /** Parsed by the launcher out of stdout, so this is protocol text and not a log message. */
    private static final String AUTHENTICATION_REJECTED = "IBC_NATIVE_EVENT AUTHENTICATION_REJECTED";
    /** Followed by a reason token and the gateway's own words for the refusal, on that one line. */
    private static final String LOGIN_REFUSED_PREFIX = "IBC_NATIVE_EVENT LOGIN_REFUSED ";
    static final String REASON_BAD_CREDENTIALS = "BAD_CREDENTIALS";
    static final String REASON_WRONG_MODE = "WRONG_MODE";
    static final String REASON_UNAVAILABLE = "UNAVAILABLE";
    static final String REASON_OTHER_SESSION = "OTHER_SESSION";
    private static final String REASON_LOCKOUT = "LOCKOUT";
    /** The second-factor dialog is up: the login now waits on a person, and so may the launcher. */
    private static final String SECOND_FACTOR_PENDING = "IBC_NATIVE_EVENT SECOND_FACTOR_PENDING";
    private static final String SECOND_FACTOR_ANSWERED = "IBC_NATIVE_EVENT SECOND_FACTOR_ANSWERED";
    /** The login is paused and another login has the session now: ending this Gateway is the launcher's decision. */
    private static final String SESSION_LEFT = "IBC_NATIVE_EVENT SESSION_LEFT";
    /** Followed by the title of a window, and its text when it has just opened, on that one line. */
    private static final String WINDOW_PREFIX = "IBC_NATIVE_EVENT WINDOW ";
    /** Followed by the setting assignment and reason when a critical configuration task could not be applied. */
    private static final String CONFIG_WARNING_PREFIX = "IBC_NATIVE_EVENT CONFIG_WARNING ";
    /** Followed by the setting assignment and reason when a required startup setting failed and READY is blocked. */
    private static final String CONFIG_FAILED_PREFIX = "IBC_NATIVE_EVENT CONFIG_FAILED ";
    private static final int MAX_WINDOW_TEXT = 300;

    private static final PropertyChangeListener TITLE_LISTENER = event -> reportTitle((String) event.getNewValue());
    private static String lastTitle = "";

    private NativeLaunch() { }

    static boolean isNativeMode() {
        return NATIVE_MODE.equals(System.getenv(MODE_VARIABLE));
    }

    static String userId() {
        return System.getenv(USER_ID_VARIABLE);
    }

    static String password() {
        return System.getenv(PASSWORD_VARIABLE);
    }

    /** Reports that IBKR definitively rejected the credentials. Terminating is the launcher's decision. */
    static void reportAuthenticationRejected() {
        Utils.logRawToConsole(AUTHENTICATION_REJECTED);
    }

    /**
     * Reports a login-phase dialog in which the gateway refused to proceed: the reason the handler recognised,
     * then the dialog's text on the same line. Terminating is the launcher's decision; the dialog stays open.
     */
    static void reportLoginRefused(String reason, String dialogText) {
        Utils.logRawToConsole(LOGIN_REFUSED_PREFIX + reason + " " + oneLine(dialogText));
    }

    /** A dialog's text without its HTML tags and line breaks. */
    static String oneLine(String dialogText) {
        return dialogText == null ? "" : dialogText.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
    }

    /** The lockout reason carries the seconds IBKR asked for, as the handler parsed them. */
    static String lockoutReason(long seconds) {
        return REASON_LOCKOUT + " " + seconds;
    }

    static void reportSecondFactorPending() {
        Utils.logRawToConsole(SECOND_FACTOR_PENDING);
    }

    static void reportSecondFactorAnswered() {
        Utils.logRawToConsole(SECOND_FACTOR_ANSWERED);
    }

    static void reportSessionLeft() {
        Utils.logRawToConsole(SESSION_LEFT);
    }

    /** Reports that a critical configuration setting could not be applied, naming the requested value and reason. */
    static void reportConfigWarning(String setting, String detail) {
        Utils.logRawToConsole(CONFIG_WARNING_PREFIX + setting + " " + oneLine(detail));
    }

    /** Reports that a required startup setting failed so the launcher can tear down and park without waiting. */
    static void reportConfigFailed(String setting, String detail) {
        Utils.logRawToConsole(CONFIG_FAILED_PREFIX + setting + " " + oneLine(detail));
    }

    /** Reports a window that has just opened, whether IBC knows it or not, and from then on each new title of it. */
    static synchronized void reportWindowOpened(Window window) {
        window.removePropertyChangeListener("title", TITLE_LISTENER);
        window.addPropertyChangeListener("title", TITLE_LISTENER);
        String text = oneLine(SwingUtils.getVisibleTexts(window));
        if (text.length() > MAX_WINDOW_TEXT) text = text.substring(0, MAX_WINDOW_TEXT);
        String title = oneLine(SwingUtils.getWindowTitle(window));
        lastTitle = withoutNumbers(title);
        Utils.logRawToConsole(WINDOW_PREFIX + title + ": " + text);
    }

    /** The sign-in window names its current step in its title, with a countdown that is not worth a line a second. */
    private static synchronized void reportTitle(String title) {
        String text = oneLine(title);
        if (text.isEmpty() || withoutNumbers(text).equals(lastTitle)) return;
        lastTitle = withoutNumbers(text);
        Utils.logRawToConsole(WINDOW_PREFIX + text);
    }

    private static String withoutNumbers(String title) {
        return title.replaceAll("[0-9]+", "");
    }

}
