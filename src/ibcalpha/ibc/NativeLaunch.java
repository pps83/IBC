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
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.SwingUtilities;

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
    private static final String REMEMBER_VARIABLE = "IBC_REMEMBER_LOGIN";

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
    /** Followed by what the subscribers of the command server are told: READY, LOGGED_OUT, CLOSING and its reason. */
    private static final String EVENT_PREFIX = "IBC_NATIVE_EVENT ";
    /** Followed by the command's first word and the answer that the command server would give. */
    private static final String REPLY_PREFIX = "IBC_NATIVE_EVENT REPLY ";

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

    /** "Remember me": the next starts can log in without the password, until IBKR ends the logins of the week. */
    static boolean rememberLogin() {
        return isNativeMode() && "yes".equals(System.getenv(REMEMBER_VARIABLE));
    }

    /**
     * Takes the commands of the command server from the input of this process, one a line. The launcher owns both ends,
     * so nothing has to be found, bound or identified, and the answers come in order with everything else it reads.
     */
    static void startCommandReader() {
        Thread reader = new Thread(NativeLaunch::readCommands, "IBC-Commands");
        reader.setDaemon(true);
        reader.start();
    }

    private static void readCommands() {
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            String command;
            while ((command = in.readLine()) != null) {
                Utils.logToConsole("received command: " + command);
                Runnable work = new CommandDispatcher(new CommandChannel(command));
                // A RESTART can wait minutes for the Gateway's timer, and a STOP must not wait behind it. The length
                // of a login pause is set here, since the last one sent counts.
                if (command.startsWith("LOGINPAUSE")) {
                    work.run();
                } else {
                    MyCachedThreadPool.getInstance().execute(work);
                }
            }
        } catch (IOException e) {
            Utils.logException(e);
        }
    }

    static void reportReply(String command, String answer) {
        Utils.logRawToConsole(REPLY_PREFIX + command.trim().split("\\s+")[0] + " " + oneLine(answer));
    }

    static void reportEvent(String event) {
        if (isNativeMode()) Utils.logRawToConsole(EVENT_PREFIX + event);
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

    private static String windowText(Window window) {
        String text = oneLine(SwingUtils.getVisibleTexts(window));
        if (text.length() > MAX_WINDOW_TEXT) {
            int end = Character.isHighSurrogate(text.charAt(MAX_WINDOW_TEXT - 1)) ? MAX_WINDOW_TEXT - 1 : MAX_WINDOW_TEXT;
            text = text.substring(0, end);
        }
        return oneLine(SwingUtils.getWindowTitle(window)) + ": " + text;
    }

    /** The dialog may be gone when doClick returns. */
    static String dialogClick(JButton button) {
        if (!isNativeMode()) return null;
        Window window = SwingUtilities.getWindowAncestor(button);
        if (!(window instanceof JDialog)) return null;
        return "DIALOG_CLICK " + oneLine(button.getText()) + "\t" + windowText(window);
    }

    static void reportDialog(String event, Window window) {
        if (isNativeMode()) reportEvent(event + " " + windowText(window));
    }

    static void reportUnhandledOrder(Window window) {
        if (!isNativeMode() || !(window instanceof JDialog)) return;
        if (SwingUtils.titleContains(window, "Order Preview") || SwingUtils.titleContains(window, "Order Confirmation")
                || SwingUtils.titleContains(window, "Order Precaution") || SwingUtils.titleContains(window, "Order Warning")
                || SwingUtils.findButton(window, "Override and Transmit") != null
                || SwingUtils.findButton(window, "Transmit") != null) {
            reportDialog("ORDER_WARNING", window);
        }
    }

    /** Reports a window that has just opened, whether IBC knows it or not, and from then on each new title of it. */
    static synchronized void reportWindowOpened(Window window) {
        window.removePropertyChangeListener("title", TITLE_LISTENER);
        window.addPropertyChangeListener("title", TITLE_LISTENER);
        lastTitle = withoutNumbers(oneLine(SwingUtils.getWindowTitle(window)));
        Utils.logRawToConsole(WINDOW_PREFIX + windowText(window));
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
