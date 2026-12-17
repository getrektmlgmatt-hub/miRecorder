package dev.rs4.capturetest;

import android.os.ParcelFileDescriptor;

interface IShellCapture {
    void destroy() = 16777114;
    // Blocks while recording 16 kHz mono PCM into pcm. Returns a status text.
    String record(in ParcelFileDescriptor pcm, int seconds) = 1;
}
