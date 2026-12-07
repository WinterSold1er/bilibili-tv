package com.csy.bilitv;

import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

/**
 * 空壳入口：验证横屏显示、D-pad 焦点、主题与 banner 资源。
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "BiliTV";

    private Button focusButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        focusButton = findViewById(R.id.btn_focus);
        if (focusButton != null) {
            focusButton.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    // D-pad 焦点验证：记录焦点变化，后续首页卡片复用此模式
                    Log.i(TAG, "focus button hasFocus=" + hasFocus);
                }
            });
            focusButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Toast.makeText(MainActivity.this,
                            R.string.focus_ok_toast, Toast.LENGTH_SHORT).show();
                }
            });
            focusButton.requestFocus();
        }
        Log.i(TAG, "MainActivity created, orientation=landscape");
    }

    @NonNull
    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
    }
}