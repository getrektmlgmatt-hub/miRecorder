package dev.rs4.capturetest;

interface IShellCapture {
    void destroy() = 16777114;
    // Blocks while recording 16 kHz mono PCM into out. Returns a status text.
    String record(in ParcelFileDescriptor out, int seconds) = 1;
}
