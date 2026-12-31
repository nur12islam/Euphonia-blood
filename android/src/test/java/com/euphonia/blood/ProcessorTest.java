package com.euphonia.blood;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor.AudioFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProcessorTest {
    @Test public void decoderFormatSeekAndBypass() throws Exception {
        double[] gains = new double[15];
        gains[8] = 6;
        ResonanceProcessor fx = new ResonanceProcessor(new ResonanceProcessor.Plan(gains, true, 48000));
        AudioFormat format = new AudioFormat(44100, 2, C.ENCODING_PCM_16BIT);
        assertEquals(format, fx.configure(format));
        fx.flush();
        ByteBuffer pcm = ByteBuffer.allocateDirect(4096).order(ByteOrder.nativeOrder());
        pcm.putShort(0, (short)16000);
        fx.queueInput(pcm);
        assertFalse(pcm.hasRemaining());
        ByteBuffer out = fx.getOutput();
        assertEquals(44100, fx.active.rate);
        assertEquals(4096, out.remaining());
        assertTrue(out.getShort(0) > 0 && out.getShort(0) < 16000);
        assertEquals(0, out.getShort(2));
        short first = out.getShort(0);
        fx.flush();
        pcm.rewind();
        fx.queueInput(pcm);
        assertEquals(first, fx.getOutput().getShort(0));
        fx.publish(new ResonanceProcessor.Plan(gains, false, 44100));
        pcm.rewind();
        pcm.putShort(3000, (short)-12345);
        fx.queueInput(pcm);
        assertEquals(-12345, fx.getOutput().getShort(3000));
        fx.queueEndOfStream();
        assertTrue(fx.isEnded());
        fx.reset();
        assertSame(AudioFormat.NOT_SET, fx.configure(new AudioFormat(48000, 6, C.ENCODING_PCM_16BIT)));
        assertTrue(fx.unsupported);
    }
}
