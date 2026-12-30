package com.unity3d.player;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;

/** Compile-only stub matching Unity 2022.3 UnityPlayerActivity (excluded from classes5.dex). */
public class UnityPlayerActivity extends Activity {
    protected UnityPlayer mUnityPlayer;

    @Override protected void onCreate(Bundle savedInstanceState) { super.onCreate(savedInstanceState); }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); }
    @Override protected void onDestroy() { super.onDestroy(); }
    @Override protected void onStart() { super.onStart(); }
    @Override protected void onStop() { super.onStop(); }
    @Override protected void onPause() { super.onPause(); }
    @Override protected void onResume() { super.onResume(); }
    @Override public void onLowMemory() { super.onLowMemory(); }
    @Override public void onTrimMemory(int level) { super.onTrimMemory(level); }
    @Override public void onConfigurationChanged(Configuration newConfig) { super.onConfigurationChanged(newConfig); }
    @Override public void onWindowFocusChanged(boolean hasFocus) { super.onWindowFocusChanged(hasFocus); }
    @Override public boolean dispatchKeyEvent(KeyEvent event) { return super.dispatchKeyEvent(event); }
    @Override public boolean onKeyUp(int keyCode, KeyEvent event) { return super.onKeyUp(keyCode, event); }
    @Override public boolean onKeyDown(int keyCode, KeyEvent event) { return super.onKeyDown(keyCode, event); }
    @Override public boolean onTouchEvent(MotionEvent event) { return super.onTouchEvent(event); }
    @Override public boolean onGenericMotionEvent(MotionEvent event) { return super.onGenericMotionEvent(event); }
}
