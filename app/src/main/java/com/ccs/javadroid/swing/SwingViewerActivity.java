package com.ccs.javadroid.swing;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.ccs.javadroid.R;
import com.ccs.javadroid.util.AppPreferences;
import com.ccs.javadroid.util.AppTheme;

/** Android window and native keyboard for a running portable Swing program. */
public class SwingViewerActivity extends AppCompatActivity implements SwingBridge.WindowListener {
    public static final String EXTRA_TITLE = "extra_window_title";
    private Toolbar toolbar;
    private Surface surface;
    private LinearLayout inputPanel;
    private EditText input;
    private boolean settingText;
    private boolean multilineInput;

    public static void launch(Context context, String title) {
        Intent i=new Intent(context,SwingViewerActivity.class).putExtra(EXTRA_TITLE,title);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); context.startActivity(i);
    }
    @Override protected void onCreate(Bundle state) {
        AppPreferences prefs=new AppPreferences(this);
        AppTheme theme=AppTheme.byId(prefs.getThemeId(),prefs);
        setTheme(theme.dark?R.style.Theme_JavaDroid:R.style.Theme_JavaDroid_Light);
        super.onCreate(state);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(0xff252525);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars=insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime=insets.getInsets(WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return insets;
        });
        toolbar=new Toolbar(this); toolbar.setTitleTextColor(theme.text); toolbar.setBackgroundColor(theme.toolbar);
        toolbar.setTitle(getIntent().getStringExtra(EXTRA_TITLE)); toolbar.setSubtitle(R.string.swing_window_subtitle);
        toolbar.setSubtitleTextColor(theme.textDim); toolbar.setNavigationIcon(R.drawable.ic_close);
        toolbar.setNavigationContentDescription(R.string.swing_close_window);
        toolbar.setNavigationOnClickListener(v -> closeWindow());
        root.addView(toolbar,new LinearLayout.LayoutParams(-1,-2));
        surface=new Surface(this); surface.setContentDescription(getString(R.string.swing_window_content));
        root.addView(surface,new LinearLayout.LayoutParams(-1,0,1));
        inputPanel=new LinearLayout(this); inputPanel.setGravity(Gravity.CENTER_VERTICAL); inputPanel.setPadding(12,4,12,4);
        input=new EditText(this); input.setId(R.id.swingTextInput); input.setTextColor(theme.text);
        input.setHintTextColor(theme.textDim); input.setHint(R.string.swing_input_hint);
        inputPanel.addView(input,new LinearLayout.LayoutParams(0,-2,1));
        Button done=new Button(this); done.setText(R.string.swing_input_done); done.setOnClickListener(v -> { if (!multilineInput) SwingBridge.dispatchEnter(); hideInput(); });
        inputPanel.addView(done,new LinearLayout.LayoutParams(-2,-2));
        inputPanel.setVisibility(View.GONE); root.addView(inputPanel,new LinearLayout.LayoutParams(-1,-2));
        setContentView(root);
        ViewCompat.requestApplyInsets(root);
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int count,int after){}
            public void onTextChanged(CharSequence s,int a,int before,int count){ if(!settingText) SwingBridge.dispatchText(s.toString()); }
            public void afterTextChanged(Editable e){}
        });
        input.setOnEditorActionListener((v,action,event) -> {
            if(action==EditorInfo.IME_ACTION_DONE || action==EditorInfo.IME_ACTION_GO){ SwingBridge.dispatchEnter(); hideInput(); return true; }
            return false;
        });
        SwingBridge.setListener(this);
    }
    private void hideInput() {
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(input.getWindowToken(),0);
        inputPanel.setVisibility(View.GONE); surface.requestFocus();
    }
    private void closeWindow(){ SwingBridge.dispatchClose(); }
    @Override public void onBackPressed(){ if(inputPanel.getVisibility()==View.VISIBLE) hideInput(); else closeWindow(); }
    @Override protected void onDestroy(){ SwingBridge.clearListener(this); super.onDestroy(); }
    @Override public void onWindowUpdated(String title,Bitmap frame,int width,int height){
        runOnUiThread(() -> { if(isFinishing()||isDestroyed())return; toolbar.setTitle(title); surface.frame=frame; surface.invalidate(); });
    }
    @Override public void onTextInputRequested(String text,boolean multiline){
        runOnUiThread(() -> {
            if(isFinishing()||isDestroyed())return;
            settingText=true;
            multilineInput=multiline;
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    | (multiline?android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE:0));
            input.setSingleLine(!multiline); input.setMaxLines(multiline?4:1); input.setImeOptions(multiline?EditorInfo.IME_FLAG_NO_EXTRACT_UI:EditorInfo.IME_ACTION_DONE);
            input.setText(text); input.setSelection(input.length()); settingText=false;
            inputPanel.setVisibility(View.VISIBLE); input.requestFocus();
            input.post(() -> ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(input,InputMethodManager.SHOW_IMPLICIT));
        });
    }
    @Override public void onWindowClosed(){ runOnUiThread(() -> { if(!isFinishing()) finish(); }); }
    private static final class Surface extends View {
        Bitmap frame; final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG); float downX,downY;
        Surface(Context c){super(c);setFocusableInTouchMode(true);}
        RectF destination(){
            if(frame==null)return new RectF();
            float scale=Math.min((float)getWidth()/frame.getWidth(),(float)getHeight()/frame.getHeight());
            float w=frame.getWidth()*scale,h=frame.getHeight()*scale;
            return new RectF((getWidth()-w)/2,(getHeight()-h)/2,(getWidth()+w)/2,(getHeight()+h)/2);
        }
        @Override protected void onDraw(Canvas canvas){super.onDraw(canvas); if(frame!=null&&!frame.isRecycled())canvas.drawBitmap(frame,null,destination(),paint);}
        @Override public boolean onTouchEvent(MotionEvent e){
            if(frame==null)return true;
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN){downX=e.getX();downY=e.getY();return true;}
            if(e.getActionMasked()==MotionEvent.ACTION_UP){
                RectF rect=destination();
                if(rect.contains(e.getX(),e.getY())&&Math.hypot(e.getX()-downX,e.getY()-downY)<24*getResources().getDisplayMetrics().density){
                    int x=(int)((e.getX()-rect.left)*frame.getWidth()/rect.width());
                    int y=(int)((e.getY()-rect.top)*frame.getHeight()/rect.height());
                    SwingBridge.dispatchTouch(x,y); performClick();
                }
                return true;
            }
            return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
    }
}
