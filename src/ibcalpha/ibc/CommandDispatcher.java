// This file is part of IBC.
// Copyright (C) 2004 Steven M. Kearns (skearns23@yahoo.com )
// Copyright (C) 2004 - 2018 Richard L King (rlking@aultan.com)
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

import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.util.concurrent.TimeUnit;
import javax.swing.JFrame;

class CommandDispatcher
        implements Runnable {

    private final CommandChannel mChannel;

    private static final int SHORTCUT_MODIFIERS = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx() | KeyEvent.ALT_DOWN_MASK; 

            
    CommandDispatcher(CommandChannel channel) {
        mChannel = channel;
    }

    @Override public void run() {
        String cmd = mChannel.getCommand();
        while (cmd != null) {
            if (cmd.equalsIgnoreCase("EXIT")) {
                mChannel.writeAck("Goodbye");
                break;
            } else if (cmd.equalsIgnoreCase("STOP")) {
                handleStopCommand();
            } else if (cmd.equalsIgnoreCase("ENABLEAPI")) {
                handleEnableAPICommand();
            } else if (cmd.equalsIgnoreCase("RECONNECTDATA")) {
            	handleReconnectDataCommand();
            } else if (cmd.equalsIgnoreCase("RECONNECTACCOUNT")) {
            	handleReconnectAccountCommand();
            } else if (cmd.equalsIgnoreCase("RESTART")) {
            	handleRestartCommand();
            } else if (cmd.equalsIgnoreCase("SUBSCRIBE")) {
                handleSubscribeCommand();
                // After a successful SUBSCRIBE the channel becomes an event-only stream
                // owned by EventBroadcaster. Leaving the loop here stops the dispatcher
                // from writing prompts or processing further commands that would
                // interleave with EVENT/STATE lines. The stream is one way: the next read
                // ends when either side closes the socket, and an abandoned one is closed here.
                if (mChannel.isSubscribed()) {
                    mChannel.getCommand();
                    break;
                }
            } else if (cmd.equalsIgnoreCase("IDENTIFY")) {
                handleIdentifyCommand();
            } else if (cmd.equalsIgnoreCase("PAUSE")) {
            	handlePauseCommand();
            } else {
                handleInvalidCommand(cmd);
            }
            mChannel.writePrompt();
            cmd = mChannel.getCommand();
        }
        mChannel.close();
    }

    private void handleIdentifyCommand() {
        mChannel.writeAck(EventBroadcaster.instance().identity());
    }

    private void handleInvalidCommand(String cmd) {
        mChannel.writeNack("Command invalid");
        Utils.logError("CommandServer: invalid command received: " + cmd);
    }

    private void handleEnableAPICommand() {
        if (SessionManager.isGateway()) {
            mChannel.writeNack("ENABLEAPI is not valid for the IB Gateway");
            return;
        }

        // run on the current thread
        (new ConfigurationTask(new EnableApiTask(mChannel))).execute();
   }

    private void handleReconnectDataCommand() {
        if (SessionManager.isFIX()) {
            mChannel.writeNack("RECONNECTDATA is not valid for the FIX Gateway");
            return;
        }
        JFrame jf = MainWindowManager.mainWindowManager().getMainWindow(1, TimeUnit.MILLISECONDS);
        if (jf == null) {
            mChannel.writeNack("the main window is not open");
            return;
        }

        KeyEvent pressed=new KeyEvent(jf,  KeyEvent.KEY_PRESSED, System.currentTimeMillis(), SHORTCUT_MODIFIERS, KeyEvent.VK_F, KeyEvent.CHAR_UNDEFINED);
        KeyEvent typed=new KeyEvent(jf, KeyEvent.KEY_TYPED, System.currentTimeMillis(), SHORTCUT_MODIFIERS, KeyEvent.VK_UNDEFINED, 'F' );
        KeyEvent released=new KeyEvent(jf, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), SHORTCUT_MODIFIERS, KeyEvent.VK_F,  KeyEvent.CHAR_UNDEFINED );
        jf.dispatchEvent(pressed);
        jf.dispatchEvent(typed);
        jf.dispatchEvent(released);
  
        mChannel.writeAck("");
   }

    private void handleReconnectAccountCommand() {
        if (SessionManager.isFIX()) {
            mChannel.writeNack("RECONNECTACCOUNT is not valid for the FIX Gateway");
            return;
        }
        JFrame jf = MainWindowManager.mainWindowManager().getMainWindow();

        KeyEvent pressed=new KeyEvent(jf,  KeyEvent.KEY_PRESSED, System.currentTimeMillis(), SHORTCUT_MODIFIERS, KeyEvent.VK_R, KeyEvent.CHAR_UNDEFINED);
        KeyEvent typed=new KeyEvent(jf, KeyEvent.KEY_TYPED, System.currentTimeMillis(), SHORTCUT_MODIFIERS, KeyEvent.VK_UNDEFINED, 'R' );
        KeyEvent released=new KeyEvent(jf, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), SHORTCUT_MODIFIERS, KeyEvent.VK_R,  KeyEvent.CHAR_UNDEFINED );
        jf.dispatchEvent(pressed);
        jf.dispatchEvent(typed);
        jf.dispatchEvent(released);

        mChannel.writeAck("");
    }

    private void handleStopCommand() {
        (new StopTask(mChannel, false, "STOP command", "STOP")).run();     // run on the current thread
    }
    
    private void handleRestartCommand() {
        if (SessionManager.isFIX()) {
            mChannel.writeNack("RESTART is not valid for the FIX Gateway");
            return;
        }
        (new RestartTask(mChannel, false)).run();     // run on the current thread
    }

    private void handleSubscribeCommand() {
        if (mChannel.isSubscribed()) {
            mChannel.writeNack("already subscribed");
            return;
        }
        // Register via the atomic acknowledge path: the ACK is queued while holding
        // the broadcaster monitor only if the subscription is accepted, so a shutdown
        // race cannot leave the client with "RES OK" followed by EOF and no CLOSING.
        final EventBroadcaster.SubscribeResult outcome = EventBroadcaster.instance().registerSubscriber(mChannel);
        switch (outcome) {
            case Accepted:
                break;
            case AlreadyRegistered:
                // Defensive only: the local isSubscribed check above should catch
                // duplicate SUBSCRIBE first. No writeNack here because the writer
                // thread owns the channel and a direct reply would interleave
                // with queued EVENT lines on mWriteLock.
                break;
            case ServerClosing:
                mChannel.writeNack("server closing");
                mChannel.close();
                break;
            case WriteFailed:
                mChannel.close();
                break;
        }
    }

    private void handlePauseCommand() {
        if (SessionManager.isFIX()) {
            mChannel.writeNack("PAUSE is not valid for the FIX Gateway");
            return;
        }
        (new RestartTask(mChannel, true)).run();     // run on the current thread
    }
}
