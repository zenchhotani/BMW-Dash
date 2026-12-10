package com.zen.bmwdash;

import android.content.ContentResolver;
import android.content.ContentValues;

/** An outside picture source (a USB camera, or glasses streaming over Wi-Fi) that can take over from the phone camera. */
interface PictureSource {
    void start();
    boolean live();
    void startClip(ContentResolver resolver, ContentValues values, UsbCamera.Clip clip);
    void stopClip();
    void release();
}
