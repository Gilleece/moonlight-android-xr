package com.limelight.binding.input;

import com.limelight.binding.video.XrShared;
import com.limelight.nvstream.input.ControllerPacket;
import com.limelight.nvstream.jni.MoonBridge;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

/**
 * Gamepad mode's pad: the number it takes beside real pads, what it says it
 * is when it arrives, its button bits against the packet's own, the slots
 * the frame hands it back in, and the host's rumble on its way down.
 */
public class XrPadTest {

    @Test
    public void sharedPlayerKeepsTheLargerUnsignedTrigger() {
        for (int a = 0; a <= 255; a++) {
            for (int b = 0; b <= 255; b++) {
                assertEquals(Math.max(a, b), XrPad.strongerTrigger((byte)a, (byte)b) & 255);
            }
        }
    }

    @Test
    public void itIsPlayerOneUnlessAPadIsThere() {
        assertEquals(0, XrPad.numberFor(0));
        // A real pad counted at the start or plugged in since
        assertEquals(1, XrPad.numberFor(0x1));
        assertEquals(2, XrPad.numberFor(0x3));
        // The first gap, not past the last pad
        assertEquals(1, XrPad.numberFor(0x5));
        assertEquals(0, XrPad.numberFor(0x6));
        assertEquals(15, XrPad.numberFor(0x7fff));
        assertEquals(-1, XrPad.numberFor(0xffff));
        // Only sixteen numbers, whatever is set above them
        assertEquals(-1, XrPad.numberFor(0x1ffff));
    }

    @Test
    public void itArrivesAsAnXboxPadWithAnalogueTriggersAndRumble() {
        assertEquals(MoonBridge.LI_CTYPE_XBOX, XrPad.TYPE);
        assertEquals(MoonBridge.LI_CCAP_ANALOG_TRIGGERS | MoonBridge.LI_CCAP_RUMBLE,
                XrPad.CAPABILITIES);
        // Not the triggers' own rumble, which the controllers cannot do apart
        assertEquals(0, XrPad.CAPABILITIES & MoonBridge.LI_CCAP_TRIGGER_RUMBLE);
        assertEquals(ControllerPacket.A_FLAG | ControllerPacket.B_FLAG | ControllerPacket.X_FLAG
                | ControllerPacket.Y_FLAG | ControllerPacket.LB_FLAG | ControllerPacket.RB_FLAG
                | ControllerPacket.LS_CLK_FLAG | ControllerPacket.RS_CLK_FLAG
                | ControllerPacket.PLAY_FLAG | ControllerPacket.BACK_FLAG
                | ControllerPacket.SPECIAL_BUTTON_FLAG | ControllerPacket.LEFT_FLAG
                | ControllerPacket.RIGHT_FLAG | ControllerPacket.UP_FLAG | ControllerPacket.DOWN_FLAG,
                XrPad.BUTTONS);
    }

    @Test
    public void itsBitsAreThePacketsOwn() {
        assertEquals(ControllerPacket.A_FLAG, XrShared.PAD_A);
        assertEquals(ControllerPacket.B_FLAG, XrShared.PAD_B);
        assertEquals(ControllerPacket.X_FLAG, XrShared.PAD_X);
        assertEquals(ControllerPacket.Y_FLAG, XrShared.PAD_Y);
        assertEquals(ControllerPacket.LB_FLAG, XrShared.PAD_LB);
        assertEquals(ControllerPacket.RB_FLAG, XrShared.PAD_RB);
        assertEquals(ControllerPacket.LS_CLK_FLAG, XrShared.PAD_LS_CLICK);
        assertEquals(ControllerPacket.RS_CLK_FLAG, XrShared.PAD_RS_CLICK);
        // The menu button is Start, as upstream maps Android's menu key
        assertEquals(ControllerPacket.PLAY_FLAG, XrShared.PAD_START);
    }

    @Test
    public void itComesBackInTheLastSlots() {
        assertEquals(XrShared.IN_MOUSE_DY + 1, XrShared.IN_PAD);
        assertEquals(XrShared.IN_PAD + 1, XrShared.IN_PAD_BUTTONS);
        assertEquals(XrShared.IN_PAD_BUTTONS + 1, XrShared.IN_PAD_LT);
        assertEquals(XrShared.IN_PAD_LT + 1, XrShared.IN_PAD_RT);
        assertEquals(XrShared.IN_PAD_RT + 1, XrShared.IN_PAD_LX);
        assertEquals(XrShared.IN_PAD_LX + 1, XrShared.IN_PAD_LY);
        assertEquals(XrShared.IN_PAD_LY + 1, XrShared.IN_PAD_RX);
        assertEquals(XrShared.IN_PAD_RX + 1, XrShared.IN_PAD_RY);
        assertEquals(XrShared.IN_PAD_RY + 1, XrShared.IN_HINT);
        assertEquals(XrShared.IN_HINT + 1, XrShared.IN_SECONDARY);
        assertEquals(XrShared.IN_WRIST + 1, XrShared.IN_DESKTOP_DIRTY);
        assertEquals(XrShared.IN_DESKTOP_POSES + XrShared.DESKTOP_VALUES, XrShared.IN_MOTION);
        assertEquals(XrShared.IN_MOTION + 4, XrShared.IN_DIAGNOSTIC);
        assertEquals(XrShared.IN_DIAGNOSTIC + 3, XrShared.IN_SLOTS);
        assertEquals(3, XrShared.COG_STATS_CELLS);
        // A stick's full tilt and the largest button bit survive the float
        // slots exactly
        assertEquals(32766, (int)(float)32766);
        assertEquals(XrShared.PAD_BUTTONS, (int)(float)XrShared.PAD_BUTTONS);
    }

    @Test
    public void theRumbleWordCarriesBothMotorsWhole() {
        long word = XrPad.rumbleWord(1, 0x1234, 0xabcd);
        assertEquals(0x1234, XrPad.rumbleLow(word));
        assertEquals(0xabcd, XrPad.rumbleHigh(word));
        // A Java short off the connection has its sign bit set past 0x7fff,
        // and still reads as the unsigned level the host meant
        word = XrPad.rumbleWord(2, (short)0xffff, (short)0x8000);
        assertEquals(0xffff, XrPad.rumbleLow(word));
        assertEquals(0x8000, XrPad.rumbleHigh(word));
        word = XrPad.rumbleWord(3, (short)0, (short)-1);
        assertEquals(0, XrPad.rumbleLow(word));
        assertEquals(0xffff, XrPad.rumbleHigh(word));
        // Neither motor reaches into the other
        word = XrPad.rumbleWord(4, 0, 0xffff);
        assertEquals(0, XrPad.rumbleLow(word));
        word = XrPad.rumbleWord(5, 0xffff, 0);
        assertEquals(0, XrPad.rumbleHigh(word));
    }

    @Test
    public void theSameRumbleAgainIsANewWord() {
        // The frame loop hands a word down when it differs from the last, so
        // the host repeating itself still re-arms the controllers
        assertNotEquals(XrPad.rumbleWord(1, 0x8000, 0x8000), XrPad.rumbleWord(2, 0x8000, 0x8000));
        assertEquals(XrPad.rumbleWord(7, 0x10, 0x20), XrPad.rumbleWord(7, 0x10, 0x20));
        // A stop is a word too, never the one before any word came
        assertNotEquals(0L, XrPad.rumbleWord(1, 0, 0));
        // And the count does not reach the motors however far it runs
        long word = XrPad.rumbleWord(0x7fffffffL, 0x0102, 0x0304);
        assertEquals(0x0102, XrPad.rumbleLow(word));
        assertEquals(0x0304, XrPad.rumbleHigh(word));
    }
}
