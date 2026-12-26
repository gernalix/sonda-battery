package io.github.gernalix.sonda.data;

import android.os.ParcelFileDescriptor;

interface IReadOnly {
    void destroy() = 16777114;
    ParcelFileDescriptor battery() = 1;
    ParcelFileDescriptor trace() = 2;
}
