package com.example.hs610bridge;

interface IStylusService {
    int open(int maxX, int maxY) = 1;
    int emitStylus(int x, int y, int pressure, int tiltX, int tiltY, boolean inRange, boolean tipDown, boolean btn1, boolean btn2) = 2;
    int emitAuxButtons(int mask) = 3;
    int emitRing(int delta) = 4;
    void close() = 5;
    void destroy() = 16777114;
}
