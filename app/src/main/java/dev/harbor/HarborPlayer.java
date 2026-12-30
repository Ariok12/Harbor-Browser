package dev.harbor;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Rational;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.util.Locale;

/** Local content only. Resume points are keyed by Harbor job ID. */
public final class HarborPlayer extends Activity {
 private static final int ACCENT=0xFF60E4CA;
 private static final long HIDE_DELAY_MS=3500L;
 private static final int SKIP_MS=10000;
 private static final float[] SPEEDS={0.5f,0.75f,1f,1.25f,1.5f,2f};
 private static final String[] SPEED_LABELS={"0.5\u00D7","0.75\u00D7","1\u00D7","1.25\u00D7","1.5\u00D7","2\u00D7"};
 private static final String[] SCALE_LABELS={"Fit","Fill","Stretch"};
 private static final String[] ORIENT_LABELS={"Auto","Landscape","Portrait"};
 private static final int SCALE_FIT=0,SCALE_FILL=1,SCALE_STRETCH=2;
 private static final int ORIENT_AUTO=0,ORIENT_LAND=1,ORIENT_PORT=2;
 private static final int DRAG_NONE=0,DRAG_SEEK=1,DRAG_BRIGHT=2,DRAG_VOL=3;

 private final Handler handler=new Handler(Looper.getMainLooper());
 private final Runnable hideRun=this::hideControls;
 private final Runnable hideHudRun=this::hideHud;
 private final Runnable hideUnlockRun=this::hideUnlock;
 private final Runnable tickRun=new Runnable(){
  public void run(){
   if(video!=null&&ready&&!scrubbing&&!inPipMode&&controlsVisible){
    updateTimeUi();
    if(video.isPlaying())handler.postDelayed(this,250L);
   }
  }
 };

 private FrameLayout root,videoBox,overlay;
 private LinearLayout topBar,bottomBar;
 private ScaledVideoView video;
 private View gestureLayer;
 private ProgressBar bufferingBar;
 private SeekBar seekBar;
 private TextView titleText,elapsedText,totalText,hudPill,speedBtn,scaleBtn;
 private ImageButton playBtn,orientBtn,pipBtn,lockBtn,replayBtn,unlockBtn;

 private Uri uri;
 private String key,title="Video";
 private MediaPlayer player;
 private AudioManager audio;
 private AudioFocusRequest focusReq;
 private boolean hasFocus,pausedByFocusLoss,ducked;
 private boolean noisyRegistered;
 private AlertDialog errorDialog;

 private boolean finished,playing=true,ready,pendingPlay,resumedOnce;
 private boolean controlsVisible=true,locked,inPipMode,scrubbing,buffering;
 private int lastPos=-1,videoWidth,videoHeight;
 private int speedIdx=2,scaleMode=SCALE_FIT,orientMode=ORIENT_AUTO;
 private float lastAppliedSpeed=1f;
 private int touchSlop;
 private int dragMode=DRAG_NONE;
 private float downX,downY,startBright,startVol;
 private int dragStartPos,dragPreviewPos;

 private final BroadcastReceiver noisyReceiver=new BroadcastReceiver(){
  public void onReceive(Context c,Intent i){
   if(AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())){
    pausedByFocusLoss=false;
    pausePlayback(true);
    if(!inPipMode&&!locked)showControls(false);
   }
  }
 };

 private final AudioManager.OnAudioFocusChangeListener focusListener=change->{
  if(change==AudioManager.AUDIOFOCUS_LOSS){
   hasFocus=false;pausedByFocusLoss=false;ducked=false;
   pausePlayback(false);
  }else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT){
   hasFocus=false;
   if(playing){pausedByFocusLoss=true;pausePlayback(false);}
  }else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK){
   ducked=true;setPlayerVolume(0.25f);
  }else if(change==AudioManager.AUDIOFOCUS_GAIN){
   hasFocus=true;
   if(ducked){ducked=false;setPlayerVolume(1f);}
   if(pausedByFocusLoss){pausedByFocusLoss=false;if(!finished&&ready)startPlayback();}
  }
 };

 static boolean supports(Transfer t){
  return t.result!=null&&"content".equals(t.result.getScheme())&&(Links.category(t.name)==1||t.stream()||t.pair()||"video".equals(t.mode));
 }
 static void open(Main a,Transfer t){
  if(supports(t))a.startActivity(new Intent(a,HarborPlayer.class)
   .setData(t.result)
   .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
   .putExtra("job",t.record.getBaseFile().getName())
   .putExtra("title",t.name));
 }
 static void forget(Transfer t){t.app.getSharedPreferences("positions",0).edit().remove(t.record.getBaseFile().getName()).apply();}

 @Override public void onCreate(Bundle state){
  super.onCreate(state);
  Intent intent=getIntent();
  key=intent.getStringExtra("job");
  uri=intent.getData();
  String extraTitle=intent.getStringExtra("title");
  if(extraTitle!=null&&!extraTitle.trim().isEmpty())title=extraTitle.trim();
  if(key==null||uri==null||!"content".equals(uri.getScheme())){finish();return;}

  if(state!=null){
   playing=state.getBoolean("playing",true);
   lastPos=state.getInt("lastPos",-1);
   speedIdx=clamp(state.getInt("speedIdx",2),0,SPEEDS.length-1);
   scaleMode=clamp(state.getInt("scaleMode",SCALE_FIT),0,SCALE_LABELS.length-1);
   orientMode=clamp(state.getInt("orientMode",ORIENT_AUTO),0,ORIENT_LABELS.length-1);
   resumedOnce=state.getBoolean("resumedOnce",false);
   finished=state.getBoolean("finished",false);
  }

  audio=(AudioManager)getSystemService(AUDIO_SERVICE);
  touchSlop=ViewConfiguration.get(this).getScaledTouchSlop();
  setupWindow();
  buildUi();
  applyOrientation(false);
  wireVideo();
  video.setVideoURI(uri);
  updateSystemBars(true);
  scheduleHide();
 }

 @SuppressWarnings("deprecation")
 private void setupWindow(){
  Window w=getWindow();
  w.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
  WindowManager.LayoutParams lp=w.getAttributes();
  lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
  w.setAttributes(lp);
  if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.R){
   w.setDecorFitsSystemWindows(false);
  }else{
   setLegacySystemUi(true);
  }
 }

 private void buildUi(){
  root=new FrameLayout(this);
  root.setBackgroundColor(Color.BLACK);

  videoBox=new FrameLayout(this);
  videoBox.setBackgroundColor(Color.BLACK);
  videoBox.setClipChildren(true);
  videoBox.setClipToPadding(true);
  videoBox.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(r-l!=or-ol||b-t!=ob-ot)applyScale();});
  video=new ScaledVideoView(this);
  video.setKeepScreenOn(false);
  videoBox.addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
  root.addView(videoBox,new FrameLayout.LayoutParams(-1,-1));

  gestureLayer=new View(this);
  gestureLayer.setClickable(true);
  gestureLayer.setFocusable(false);
  gestureLayer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
  attachGestures(gestureLayer);
  root.addView(gestureLayer,new FrameLayout.LayoutParams(-1,-1));

  overlay=new FrameLayout(this);
  overlay.setClipToPadding(false);
  root.addView(overlay,new FrameLayout.LayoutParams(-1,-1));

  // Center buffering spinner
  bufferingBar=new ProgressBar(this);
  bufferingBar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
  bufferingBar.setVisibility(View.VISIBLE);
  FrameLayout.LayoutParams bp=new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.CENTER);
  root.addView(bufferingBar,bp);

  // Center replay button
  replayBtn=makeIconButton(IconDrawable.REPLAY,28,"Replay");
  GradientDrawable rbg=new GradientDrawable();
  rbg.setShape(GradientDrawable.OVAL);
  rbg.setColor(0xCC0B1624);
  rbg.setStroke(dp(2),ACCENT);
  replayBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4460E4CA),rbg,null));
  replayBtn.setVisibility(finished?View.VISIBLE:View.GONE);
  replayBtn.setOnClickListener(v->replay());
  root.addView(replayBtn,new FrameLayout.LayoutParams(dp(64),dp(64),Gravity.CENTER));

  // Floating gesture HUD pill
  hudPill=new TextView(this);
  hudPill.setTextColor(Color.WHITE);
  hudPill.setTextSize(TypedValue.COMPLEX_UNIT_SP,14);
  hudPill.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
  hudPill.setFontFeatureSettings("tnum");
  hudPill.setPadding(dp(16),dp(8),dp(16),dp(8));
  GradientDrawable hbg=new GradientDrawable();
  hbg.setCornerRadius(dp(20));
  hbg.setColor(0xD90B1624);
  hbg.setStroke(dp(1),0x33FFFFFF);
  hudPill.setBackground(hbg);
  hudPill.setVisibility(View.GONE);
  FrameLayout.LayoutParams hp=new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER);
  hp.bottomMargin=dp(72);
  root.addView(hudPill,hp);

  // Lock-mode unlock button
  unlockBtn=makeIconButton(IconDrawable.UNLOCK,24,"Unlock controls");
  GradientDrawable ubg=new GradientDrawable();
  ubg.setShape(GradientDrawable.OVAL);
  ubg.setColor(0xCC0B1624);
  ubg.setStroke(dp(1),0x55FFFFFF);
  unlockBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF),ubg,null));
  unlockBtn.setVisibility(View.GONE);
  unlockBtn.setOnClickListener(v->toggleLock());
  FrameLayout.LayoutParams up=new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.CENTER_VERTICAL|Gravity.START);
  up.leftMargin=dp(20);
  overlay.addView(unlockBtn,up);

  // Top bar
  topBar=new LinearLayout(this);
  topBar.setClickable(true);
  topBar.setOrientation(LinearLayout.HORIZONTAL);
  topBar.setGravity(Gravity.CENTER_VERTICAL);
  topBar.setPadding(dp(6),dp(8),dp(8),dp(20));
  topBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xD9000000,0x66000000,0x00000000}));

  ImageButton backBtn=makeIconButton(IconDrawable.BACK,22,"Close");
  backBtn.setOnClickListener(v->finish());
  topBar.addView(backBtn,new LinearLayout.LayoutParams(dp(44),dp(44)));

  titleText=new TextView(this);
  titleText.setText(title);
  titleText.setTextColor(Color.WHITE);
  titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP,16);
  titleText.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
  titleText.setSingleLine(true);
  titleText.setEllipsize(TextUtils.TruncateAt.END);
  titleText.setPadding(dp(4),0,dp(8),0);
  topBar.addView(titleText,new LinearLayout.LayoutParams(0,-2,1f));

  orientBtn=makeIconButton(IconDrawable.ORIENT,20,"Orientation");
  orientBtn.setOnClickListener(v->{orientMode=(orientMode+1)%ORIENT_LABELS.length;applyOrientation(true);scheduleHide();});
  topBar.addView(orientBtn,new LinearLayout.LayoutParams(dp(40),dp(40)));

  pipBtn=makeIconButton(IconDrawable.PIP,20,"Picture in picture");
  pipBtn.setVisibility(supportsPip()?View.VISIBLE:View.GONE);
  pipBtn.setOnClickListener(v->enterPip());
  topBar.addView(pipBtn,new LinearLayout.LayoutParams(dp(40),dp(40)));

  ImageButton openBtn=makeIconButton(IconDrawable.OPEN,20,"Open with");
  openBtn.setOnClickListener(v->{pausePlayback(true);openExternal();});
  topBar.addView(openBtn,new LinearLayout.LayoutParams(dp(40),dp(40)));

  overlay.addView(topBar,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP));

  // Bottom bar
  bottomBar=new LinearLayout(this);
  bottomBar.setClickable(true);
  bottomBar.setOrientation(LinearLayout.VERTICAL);
  bottomBar.setPadding(dp(12),dp(24),dp(12),dp(10));
  bottomBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,new int[]{0xE6000000,0x88000000,0x00000000}));

  LinearLayout timeRow=new LinearLayout(this);
  timeRow.setOrientation(LinearLayout.HORIZONTAL);
  timeRow.setGravity(Gravity.CENTER_VERTICAL);

  elapsedText=makeTimeText();
  totalText=makeTimeText();
  timeRow.addView(elapsedText,new LinearLayout.LayoutParams(-2,-2));

  seekBar=new SeekBar(this);
  seekBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
  seekBar.setThumbTintList(ColorStateList.valueOf(ACCENT));
  seekBar.setProgressBackgroundTintList(ColorStateList.valueOf(0x55FFFFFF));
  seekBar.setPadding(dp(12),dp(8),dp(12),dp(8));
  seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar bar){scrubbing=true;handler.removeCallbacks(hideRun);}
   public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){
    if(fromUser){elapsedText.setText(formatTime(progress));}
   }
   public void onStopTrackingTouch(SeekBar bar){
    scrubbing=false;
    if(ready){
     int target=bar.getProgress();
     finished=false;replayBtn.setVisibility(View.GONE);
     video.seekTo(target);lastPos=target;
     if(playing)startTicker();
    }
    scheduleHide();
   }
  });
  timeRow.addView(seekBar,new LinearLayout.LayoutParams(0,-2,1f));
  timeRow.addView(totalText,new LinearLayout.LayoutParams(-2,-2));
  bottomBar.addView(timeRow,new LinearLayout.LayoutParams(-1,-2));

  LinearLayout btnRow=new LinearLayout(this);
  btnRow.setOrientation(LinearLayout.HORIZONTAL);
  btnRow.setGravity(Gravity.CENTER_VERTICAL);
  btnRow.setPadding(0,dp(4),0,0);

  lockBtn=makeIconButton(IconDrawable.LOCK,20,"Lock controls");
  lockBtn.setOnClickListener(v->toggleLock());
  btnRow.addView(lockBtn,new LinearLayout.LayoutParams(dp(40),dp(40)));

  View leftSpacer=new View(this);
  btnRow.addView(leftSpacer,new LinearLayout.LayoutParams(0,1,1f));

  TextView rewBtn=makeSkipText("-10s","Rewind 10 seconds");
  rewBtn.setOnClickListener(v->{seekBy(-SKIP_MS);scheduleHide();});
  btnRow.addView(rewBtn,new LinearLayout.LayoutParams(dp(46),dp(42)));

  playBtn=makeIconButton(playing?IconDrawable.PAUSE:IconDrawable.PLAY,26,"Play or pause");
  GradientDrawable pbg=new GradientDrawable();
  pbg.setShape(GradientDrawable.OVAL);
  pbg.setColor(0x33FFFFFF);
  playBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x5560E4CA),pbg,null));
  playBtn.setOnClickListener(v->togglePlayPause());
  LinearLayout.LayoutParams playLp=new LinearLayout.LayoutParams(dp(50),dp(50));
  playLp.leftMargin=dp(8);playLp.rightMargin=dp(8);
  btnRow.addView(playBtn,playLp);

  TextView fwdBtn=makeSkipText("+10s","Forward 10 seconds");
  fwdBtn.setOnClickListener(v->{seekBy(SKIP_MS);scheduleHide();});
  btnRow.addView(fwdBtn,new LinearLayout.LayoutParams(dp(46),dp(42)));

  View rightSpacer=new View(this);
  btnRow.addView(rightSpacer,new LinearLayout.LayoutParams(0,1,1f));

  speedBtn=makePillButton(SPEED_LABELS[speedIdx],"Playback speed");
  speedBtn.setOnClickListener(v->cycleSpeed());
  LinearLayout.LayoutParams spLp=new LinearLayout.LayoutParams(-2,dp(32));
  spLp.rightMargin=dp(6);
  btnRow.addView(speedBtn,spLp);

  scaleBtn=makePillButton(SCALE_LABELS[scaleMode],"Scale mode");
  scaleBtn.setOnClickListener(v->cycleScale());
  btnRow.addView(scaleBtn,new LinearLayout.LayoutParams(-2,dp(32)));

  bottomBar.addView(btnRow,new LinearLayout.LayoutParams(-1,-2));
  overlay.addView(bottomBar,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));

  // Pad overlay chrome only so the video remains true edge-to-edge.
  overlay.setOnApplyWindowInsetsListener(this::applyOverlayInsets);

  setContentView(root);
 }

 @SuppressWarnings("deprecation")
 private WindowInsets applyOverlayInsets(View v,WindowInsets insets){
  int l,t,r,b;
  if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.R){
   Insets bar=insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
   l=bar.left;t=bar.top;r=bar.right;b=bar.bottom;
  }else{
   l=insets.getSystemWindowInsetLeft();t=insets.getSystemWindowInsetTop();
   r=insets.getSystemWindowInsetRight();b=insets.getSystemWindowInsetBottom();
   DisplayCutout cut=insets.getDisplayCutout();
   if(cut!=null){
    l=Math.max(l,cut.getSafeInsetLeft());t=Math.max(t,cut.getSafeInsetTop());
    r=Math.max(r,cut.getSafeInsetRight());b=Math.max(b,cut.getSafeInsetBottom());
   }
  }
  v.setPadding(l,t,r,b);
  return insets;
 }

 private void wireVideo(){
  video.getHolder().addCallback(new SurfaceHolder.Callback(){
   public void surfaceCreated(SurfaceHolder h){}
   public void surfaceChanged(SurfaceHolder h,int format,int width,int height){}
   public void surfaceDestroyed(SurfaceHolder h){
    if(ready&&!finished){
     int pos=safeCurrentPosition();
     if(pos>0)lastPos=pos;
    }
    ready=false;
    player=null;
    lastAppliedSpeed=1f;
   }
  });

  video.setOnPreparedListener(mp->{
   player=mp;
   lastAppliedSpeed=1f;
   ready=true;
   videoWidth=mp.getVideoWidth();
   videoHeight=mp.getVideoHeight();
   mp.setOnVideoSizeChangedListener((m,w,h)->{videoWidth=w;videoHeight=h;applyScale();});
   applyScale();
   buffering=false;
   bufferingBar.setVisibility(View.GONE);
   setPlayerVolume(ducked?0.25f:1f);

   int dur=safeDuration();
   int target=-1;
   if(lastPos>=0){
    if(lastPos>0&&(dur<=0||lastPos<dur-500))target=lastPos;
   }else{
    int saved=getSharedPreferences("positions",0).getInt(key,0);
    if(saved>2000&&(dur<=0||saved<dur-2000)){
     target=saved;
     if(!resumedOnce){
      Toast.makeText(this,"Resuming playback",Toast.LENGTH_SHORT).show();
      resumedOnce=true;
     }
    }
   }
   if(target>0)video.seekTo(target);
   lastPos=Math.max(0,target);
   updateTimeUi();

   if(finished){
    replayBtn.setVisibility(View.VISIBLE);
    showControls(false);
    return;
   }
   replayBtn.setVisibility(View.GONE);
   if(playing&&!pausedByFocusLoss){
    pendingPlay=true;
    if(hasWindowFocus()||inPipMode)startPlayback();
    else updatePlayIcon(false);
   }else{
    updatePlayIcon(false);
    showControls(false);
   }
  });

  video.setOnInfoListener((mp,what,extra)->{
   if(what==MediaPlayer.MEDIA_INFO_BUFFERING_START){
    buffering=true;
    bufferingBar.setVisibility(View.VISIBLE);
    handler.removeCallbacks(hideRun);
    return true;
   }else if(what==MediaPlayer.MEDIA_INFO_BUFFERING_END||what==MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START){
    buffering=false;
    bufferingBar.setVisibility(View.GONE);
    scheduleHide();
    return true;
   }
   return false;
  });

  video.setOnCompletionListener(mp->{
   finished=true;playing=false;pendingPlay=false;pausedByFocusLoss=false;
   buffering=false;bufferingBar.setVisibility(View.GONE);
   video.setKeepScreenOn(false);
   lastPos=0;
   getSharedPreferences("positions",0).edit().remove(key).apply();
   int dur=safeDuration();
   if(dur>0){seekBar.setMax(dur);seekBar.setProgress(dur);elapsedText.setText(formatTime(dur));}
   updatePlayIcon(false);
   stopTicker();
   locked=false;
   unlockBtn.setVisibility(View.GONE);
   if(!inPipMode){
    replayBtn.setVisibility(View.VISIBLE);
    showControls(false);
   }
  });

  video.setOnErrorListener((mp,what,extra)->{
   ready=false;player=null;finished=true;playing=false;pendingPlay=false;
   buffering=false;bufferingBar.setVisibility(View.GONE);
   video.setKeepScreenOn(false);
   stopTicker();
   if(!isFinishing()&&!isDestroyed()){
    String msg=String.format(Locale.US,"Try another installed video player.\n(Error %d/%d)",what,extra);
    errorDialog=new AlertDialog.Builder(this)
     .setTitle("Can't play this file here")
     .setMessage(msg)
     .setNegativeButton("Close",(d,i)->finish())
     .setPositiveButton("Open with",(d,i)->{openExternal();finish();})
     .setOnCancelListener(d->finish())
     .show();
   }
   return true;
  });
 }

 private void attachGestures(View target){
  GestureDetector detector=new GestureDetector(this,new GestureDetector.SimpleOnGestureListener(){
   public boolean onDown(MotionEvent e){return true;}
   public boolean onSingleTapConfirmed(MotionEvent e){
    if(inPipMode)return false;
    if(locked){showUnlockBriefly();return true;}
    if(controlsVisible)hideControls();else showControls(true);
    return true;
   }
   public boolean onDoubleTap(MotionEvent e){
    if(locked||inPipMode||!ready)return false;
    float w=target.getWidth();
    if(e.getX()<w/3f){
     seekBy(-SKIP_MS);showHud("\u00AB 10s",900L);
    }else if(e.getX()>w*2f/3f){
     seekBy(SKIP_MS);showHud("10s \u00BB",900L);
    }else{
     togglePlayPause();
    }
    return true;
   }
  });

  target.setOnTouchListener((v,e)->{
   if(inPipMode)return false;
   detector.onTouchEvent(e);
   int action=e.getActionMasked();
   if(locked){
    if(action==MotionEvent.ACTION_UP)v.performClick();
    return true;
   }
   if(action==MotionEvent.ACTION_DOWN){
    dragMode=DRAG_NONE;
    downX=e.getX();downY=e.getY();
    dragStartPos=safeCurrentPosition();dragPreviewPos=dragStartPos;
    startBright=readBrightness();
    startVol=audio!=null?audio.getStreamVolume(AudioManager.STREAM_MUSIC):0f;
    return true;
   }else if(action==MotionEvent.ACTION_MOVE){
    float dx=e.getX()-downX,dy=e.getY()-downY;
    if(dragMode==DRAG_NONE){
     if(Math.abs(dx)<touchSlop&&Math.abs(dy)<touchSlop)return true;
     if(Math.abs(dx)>Math.abs(dy)){
      if(!ready||safeDuration()<=0)return true;
      dragMode=DRAG_SEEK;
      handler.removeCallbacks(hideRun);
      stopTicker();
     }else{
      dragMode=downX<v.getWidth()/2f?DRAG_BRIGHT:DRAG_VOL;
     }
    }
    if(dragMode==DRAG_SEEK){
     int dur=safeDuration();
     int span=Math.max(15000,Math.min(dur,180000));
     int delta=Math.round((dx/Math.max(1f,v.getWidth()))*span);
     dragPreviewPos=clamp(dragStartPos+delta,0,dur);
     int actualDeltaSec=(dragPreviewPos-dragStartPos)/1000;
     String sign=actualDeltaSec>=0?"+":"";
     showHud(String.format(Locale.US,"%s%ds   %s",sign,actualDeltaSec,formatTime(dragPreviewPos)),1200L);
     if(controlsVisible){seekBar.setProgress(dragPreviewPos);elapsedText.setText(formatTime(dragPreviewPos));}
    }else if(dragMode==DRAG_BRIGHT){
     float next=clampF(startBright-dy/Math.max(1f,v.getHeight()*0.7f),0.01f,1f);
     WindowManager.LayoutParams lp=getWindow().getAttributes();
     lp.screenBrightness=next;
     getWindow().setAttributes(lp);
     showHud(String.format(Locale.US,"Brightness %d%%",Math.round(next*100f)),900L);
    }else if(dragMode==DRAG_VOL&&audio!=null){
     int max=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
     if(max>0){
      float next=clampF(startVol-dy/Math.max(1f,v.getHeight()*0.7f)*max,0f,max);
      try{audio.setStreamVolume(AudioManager.STREAM_MUSIC,Math.round(next),0);}
      catch(SecurityException ignored){}
      showHud(String.format(Locale.US,"Volume %d%%",Math.round(next*100f/max)),900L);
     }
    }
    return true;
   }else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
    if(dragMode==DRAG_SEEK){
     if(action==MotionEvent.ACTION_UP&&ready){
      finished=false;replayBtn.setVisibility(View.GONE);
      video.seekTo(dragPreviewPos);lastPos=dragPreviewPos;
      seekBar.setProgress(dragPreviewPos);elapsedText.setText(formatTime(dragPreviewPos));
     }else{
      updateTimeUi();
     }
     if(playing)startTicker();
     scheduleHide();
    }else if(dragMode==DRAG_NONE&&action==MotionEvent.ACTION_UP){
     v.performClick();
    }
    dragMode=DRAG_NONE;
    return true;
   }
   return true;
  });
 }

 private float readBrightness(){
  float cur=getWindow().getAttributes().screenBrightness;
  if(cur>=0f)return cur;
  try{return Settings.System.getInt(getContentResolver(),Settings.System.SCREEN_BRIGHTNESS,128)/255f;}
  catch(RuntimeException e){return 0.5f;}
 }

 private void togglePlayPause(){
  if(finished){replay();return;}
  if(!ready)return;
  if(video.isPlaying()){
   pausedByFocusLoss=false;
   pausePlayback(true);
   showControls(false);
  }else{
   startPlayback();
   scheduleHide();
  }
 }

 private void replay(){
  finished=false;lastPos=0;pausedByFocusLoss=false;
  replayBtn.setVisibility(View.GONE);
  if(ready){
   video.seekTo(0);
   startPlayback();
   showControls(true);
  }else{
   playing=true;pendingPlay=true;
   video.setVideoURI(uri);
  }
 }

 private void seekBy(int deltaMs){
  if(!ready)return;
  int dur=safeDuration();
  int cur=safeCurrentPosition();
  int next=dur>0?clamp(cur+deltaMs,0,dur):Math.max(0,cur+deltaMs);
  finished=false;replayBtn.setVisibility(View.GONE);
  video.seekTo(next);lastPos=next;
  if(dur>0)seekBar.setMax(dur);
  seekBar.setProgress(next);elapsedText.setText(formatTime(next));
 }

 private void startPlayback(){
  if(!ready||finished)return;
  if(!requestFocus()){
   playing=false;pendingPlay=false;
   updatePlayIcon(false);
   return;
  }
  playing=true;pendingPlay=false;
  video.start();
  applySpeed();
  video.setKeepScreenOn(true);
  updatePlayIcon(true);
  startTicker();
 }

 private void pausePlayback(boolean abandon){
  playing=false;pendingPlay=false;
  if(video!=null){
   if(ready&&video.isPlaying())video.pause();
   video.setKeepScreenOn(false);
  }
  if(abandon)abandonFocus();
  updatePlayIcon(false);
  stopTicker();
  handler.removeCallbacks(hideRun);
 }

 private void applySpeed(){
  if(player==null||!ready)return;
  float s=SPEEDS[speedIdx];
  if(s==1f&&lastAppliedSpeed==1f)return;
  try{
   PlaybackParams p=player.getPlaybackParams();
   if(p==null)p=new PlaybackParams();
   p.setSpeed(s);
   player.setPlaybackParams(p);
   lastAppliedSpeed=s;
  }catch(RuntimeException ignored){}
 }

 private void cycleSpeed(){
  speedIdx=(speedIdx+1)%SPEEDS.length;
  speedBtn.setText(SPEED_LABELS[speedIdx]);
  if(video!=null&&ready&&video.isPlaying())applySpeed();
  showHud(SPEED_LABELS[speedIdx],850L);
  scheduleHide();
 }

 private void cycleScale(){
  scaleMode=(scaleMode+1)%SCALE_LABELS.length;
  scaleBtn.setText(SCALE_LABELS[scaleMode]);
  applyScale();
  showHud(SCALE_LABELS[scaleMode],850L);
  scheduleHide();
 }

 private void applyScale(){
  if(videoBox==null||video==null)return;
  int cw=videoBox.getWidth(),ch=videoBox.getHeight();
  if(cw<=0||ch<=0)return;
  int w=cw,h=ch;
  if(videoWidth>0&&videoHeight>0&&scaleMode!=SCALE_STRETCH){
   float vr=(float)videoWidth/videoHeight,cr=(float)cw/ch;
   if(scaleMode==SCALE_FIT){
    if(vr>cr)h=Math.round(cw/vr);else w=Math.round(ch*vr);
   }else{ // Fill (crop)
    if(vr>cr)w=Math.round(ch*vr);else h=Math.round(cw/vr);
   }
  }
  w=Math.max(1,w);h=Math.max(1,h);
  FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)video.getLayoutParams();
  if(lp.width!=w||lp.height!=h){
   lp.width=w;lp.height=h;lp.gravity=Gravity.CENTER;
   video.setLayoutParams(lp);
  }
 }

 private void applyOrientation(boolean announce){
  int req=orientMode==ORIENT_LAND?ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
   :orientMode==ORIENT_PORT?ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
   :ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
  setRequestedOrientation(req);
  if(announce)showHud(ORIENT_LABELS[orientMode],850L);
 }

 private void toggleLock(){
  locked=!locked;
  if(locked){
   handler.removeCallbacks(hideRun);
   topBar.animate().withEndAction(null).cancel();bottomBar.animate().withEndAction(null).cancel();
   topBar.setVisibility(View.GONE);
   bottomBar.setVisibility(View.GONE);
   controlsVisible=false;
   updateSystemBars(false);
   showUnlockBriefly();
  }else{
   handler.removeCallbacks(hideUnlockRun);
   unlockBtn.setVisibility(View.GONE);
   showControls(true);
  }
 }

 private void hideUnlock(){if(unlockBtn!=null)unlockBtn.setVisibility(View.GONE);}

 private void showUnlockBriefly(){
  handler.removeCallbacks(hideUnlockRun);
  unlockBtn.setVisibility(View.VISIBLE);
  handler.postDelayed(hideUnlockRun,2500L);
 }

 private void showControls(boolean autoHide){
  if(inPipMode||locked)return;
  handler.removeCallbacks(hideRun);
  controlsVisible=true;
  topBar.animate().withEndAction(null).cancel();bottomBar.animate().withEndAction(null).cancel();
  if(topBar.getVisibility()!=View.VISIBLE){topBar.setAlpha(0f);topBar.setVisibility(View.VISIBLE);}
  if(bottomBar.getVisibility()!=View.VISIBLE){bottomBar.setAlpha(0f);bottomBar.setVisibility(View.VISIBLE);}
  topBar.animate().alpha(1f).setDuration(160L).start();
  bottomBar.animate().alpha(1f).setDuration(160L).start();
  updateSystemBars(true);
  updateTimeUi();
  if(playing&&ready)startTicker();
  if(autoHide)scheduleHide();
 }

 private void hideControls(){
  if(scrubbing||buffering||finished||!playing||inPipMode||locked)return;
  handler.removeCallbacks(hideRun);
  controlsVisible=false;
  stopTicker();
  topBar.animate().alpha(0f).setDuration(180L).withEndAction(()->{if(!controlsVisible)topBar.setVisibility(View.GONE);}).start();
  bottomBar.animate().alpha(0f).setDuration(180L).withEndAction(()->{if(!controlsVisible)bottomBar.setVisibility(View.GONE);}).start();
  updateSystemBars(false);
 }

 private void scheduleHide(){
  handler.removeCallbacks(hideRun);
  if(playing&&!scrubbing&&!buffering&&!finished&&!locked&&!inPipMode){
   handler.postDelayed(hideRun,HIDE_DELAY_MS);
  }
 }

 private void showHud(String text,long durationMs){
  if(inPipMode)return;
  handler.removeCallbacks(hideHudRun);
  hudPill.animate().withEndAction(null).cancel();
  hudPill.setText(text);
  hudPill.setVisibility(View.VISIBLE);
  hudPill.setAlpha(1f);
  handler.postDelayed(hideHudRun,durationMs);
 }

 private void hideHud(){
  hudPill.animate().alpha(0f).setDuration(160L).withEndAction(()->hudPill.setVisibility(View.GONE)).start();
 }

 private void startTicker(){
  handler.removeCallbacks(tickRun);
  if(controlsVisible&&!inPipMode)handler.post(tickRun);
 }

 private void stopTicker(){handler.removeCallbacks(tickRun);}

 private void updateTimeUi(){
  if(video==null)return;
  int dur=safeDuration();
  int pos=ready?safeCurrentPosition():Math.max(0,lastPos);
  if(dur>0){
   seekBar.setMax(dur);
   seekBar.setProgress(clamp(pos,0,dur));
   totalText.setText(formatTime(dur));
  }else{
   totalText.setText(formatTime(0));
  }
  elapsedText.setText(formatTime(pos));
 }

 private void updatePlayIcon(boolean isPlaying){
  if(playBtn!=null)((IconDrawable)playBtn.getDrawable()).setKind(isPlaying?IconDrawable.PAUSE:IconDrawable.PLAY);
 }

 private void updateSystemBars(boolean show){
  if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.R){
   WindowInsetsController c=getWindow().getInsetsController();
   if(c!=null){
    c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    if(show)c.show(WindowInsets.Type.systemBars());
    else c.hide(WindowInsets.Type.systemBars());
   }
  }else{
   setLegacySystemUi(show);
  }
 }

 @SuppressWarnings("deprecation")
 private void setLegacySystemUi(boolean show){
  int flags=View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
  if(!show)flags|=View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_FULLSCREEN;
  getWindow().getDecorView().setSystemUiVisibility(flags);
 }

 private boolean supportsPip(){
  return getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
 }

 private void enterPip(){
  if(!supportsPip()||isInPictureInPictureMode())return;
  float ratio=(videoWidth>0&&videoHeight>0)?(float)videoWidth/videoHeight:16f/9f;
  ratio=clampF(ratio,0.42f,2.39f);
  Rational r=new Rational(Math.round(ratio*1000f),1000);
  try{
   enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(r).build());
  }catch(RuntimeException ignored){}
 }

 private void openExternal(){
  String mime=null;
  try{mime=getContentResolver().getType(uri);}catch(RuntimeException ignored){}
  if(mime==null||mime.isEmpty())mime="video/*";
  try{
   startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri,mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
  }catch(RuntimeException e){
   Toast.makeText(this,"No compatible player",Toast.LENGTH_SHORT).show();
  }
 }

 private boolean requestFocus(){
  if(audio==null)return true;
  if(hasFocus)return true;
  if(focusReq==null){
   AudioAttributes attrs=new AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
    .build();
   focusReq=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
    .setAudioAttributes(attrs)
    .setOnAudioFocusChangeListener(focusListener)
    .build();
  }
  hasFocus=audio.requestAudioFocus(focusReq)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
  return hasFocus;
 }

 private void abandonFocus(){
  if(audio!=null&&focusReq!=null){
   audio.abandonAudioFocusRequest(focusReq);
  }
  hasFocus=false;
  ducked=false;
 }

 private void setPlayerVolume(float v){
  if(player!=null&&ready){
   try{player.setVolume(v,v);}catch(RuntimeException ignored){}
  }
 }

 private int safeDuration(){
  if(video==null||!ready)return 0;
  try{return Math.max(0,video.getDuration());}catch(RuntimeException e){return 0;}
 }

 private int safeCurrentPosition(){
  if(video==null||!ready)return 0;
  try{return Math.max(0,video.getCurrentPosition());}catch(RuntimeException e){return 0;}
 }

 @Override protected void onStart(){
  super.onStart();
  if(!noisyRegistered){
   IntentFilter filter=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
   if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.TIRAMISU){
    registerReceiver(noisyReceiver,filter,Context.RECEIVER_NOT_EXPORTED);
   }else{
    registerReceiver(noisyReceiver,filter);
   }
   noisyRegistered=true;
  }
 }

 @Override protected void onResume(){
  super.onResume();
  if(video!=null&&!finished&&playing&&!pausedByFocusLoss){
   if(ready&&hasWindowFocus())startPlayback();
   else pendingPlay=true;
  }
  updatePlayIcon(video!=null&&ready&&video.isPlaying());
 }

 @Override public void onWindowFocusChanged(boolean hasWindowFocus){
  super.onWindowFocusChanged(hasWindowFocus);
  if(hasWindowFocus){
   if(pendingPlay&&ready&&!finished&&!pausedByFocusLoss)startPlayback();
   if(!controlsVisible&&!inPipMode)updateSystemBars(false);
  }
 }

 @Override public void onUserLeaveHint(){
  super.onUserLeaveHint();
  if(!isFinishing()&&video!=null&&ready&&playing&&!finished&&supportsPip()&&!isInPictureInPictureMode()){
   enterPip();
  }
 }

 @Override public void onPictureInPictureModeChanged(boolean isInPip,Configuration newConfig){
  super.onPictureInPictureModeChanged(isInPip,newConfig);
  inPipMode=isInPip;
  if(isInPip){
   handler.removeCallbacks(hideRun);
   handler.removeCallbacks(hideHudRun);
   handler.removeCallbacks(hideUnlockRun);
   stopTicker();
   controlsVisible=false;
   overlay.setVisibility(View.GONE);
   hudPill.setVisibility(View.GONE);
   replayBtn.setVisibility(View.GONE);
  }else{
   overlay.setVisibility(View.VISIBLE);
   if(finished)replayBtn.setVisibility(View.VISIBLE);
   applyScale();
   if(!locked)showControls(true);
  }
 }

 @Override public void onConfigurationChanged(Configuration newConfig){
  super.onConfigurationChanged(newConfig);
  if(videoBox!=null)videoBox.post(this::applyScale);
 }

 @Override protected void onPause(){
  if(video!=null&&ready&&!finished){
   int pos=safeCurrentPosition();
   if(pos>0){
    lastPos=pos;
    getSharedPreferences("positions",0).edit().putInt(key,pos).apply();
   }
  }
  super.onPause();
 }

 @Override protected void onStop(){
  if(noisyRegistered){
   try{unregisterReceiver(noisyReceiver);}catch(IllegalArgumentException ignored){}
   noisyRegistered=false;
  }
  stopTicker();
  handler.removeCallbacks(hideRun);
  if(video!=null){
   if(ready&&!finished){
    int pos=safeCurrentPosition();
    if(pos>0){
     lastPos=pos;
     getSharedPreferences("positions",0).edit().putInt(key,pos).apply();
    }
    if(video.isPlaying())video.pause();
   }
   playing=false;pendingPlay=false;
   updatePlayIcon(false);
   video.setKeepScreenOn(false);
  }
  abandonFocus();
  super.onStop();
 }

 @Override protected void onSaveInstanceState(Bundle out){
  super.onSaveInstanceState(out);
  if(video!=null&&ready&&!finished){
   int pos=safeCurrentPosition();
   if(pos>0)lastPos=pos;
  }
  out.putBoolean("playing",playing);
  out.putInt("lastPos",lastPos);
  out.putInt("speedIdx",speedIdx);
  out.putInt("scaleMode",scaleMode);
  out.putInt("orientMode",orientMode);
  out.putBoolean("resumedOnce",resumedOnce);
  out.putBoolean("finished",finished);
 }

 @Override protected void onDestroy(){
  handler.removeCallbacksAndMessages(null);
  if(errorDialog!=null){errorDialog.dismiss();errorDialog=null;}
  if(noisyRegistered){
   try{unregisterReceiver(noisyReceiver);}catch(IllegalArgumentException ignored){}
   noisyRegistered=false;
  }
  abandonFocus();
  if(video!=null)video.stopPlayback();
  super.onDestroy();
 }

 private ImageButton makeIconButton(int kind,int iconDp,String desc){
  ImageButton b=new ImageButton(this);
  IconDrawable d=new IconDrawable(kind,dp(iconDp));
  b.setImageDrawable(d);
  b.setScaleType(ImageView.ScaleType.CENTER);
  b.setContentDescription(desc);
  b.setPadding(0,0,0,0);
  GradientDrawable mask=new GradientDrawable();
  mask.setShape(GradientDrawable.OVAL);
  mask.setColor(Color.WHITE);
  b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF),null,mask));
  return b;
 }

 private TextView makeSkipText(String label,String desc){
  TextView t=new TextView(this);
  t.setText(label);
  t.setContentDescription(desc);
  t.setTextColor(Color.WHITE);
  t.setTextSize(TypedValue.COMPLEX_UNIT_SP,13);
  t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
  t.setGravity(Gravity.CENTER);
  GradientDrawable mask=new GradientDrawable();
  mask.setCornerRadius(dp(18));
  mask.setColor(Color.WHITE);
  t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF),null,mask));
  return t;
 }

 private TextView makePillButton(String label,String desc){
  TextView t=new TextView(this);
  t.setText(label);
  t.setContentDescription(desc);
  t.setTextColor(Color.WHITE);
  t.setTextSize(TypedValue.COMPLEX_UNIT_SP,12);
  t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
  t.setGravity(Gravity.CENTER);
  t.setPadding(dp(10),0,dp(10),0);
  GradientDrawable bg=new GradientDrawable();
  bg.setCornerRadius(dp(16));
  bg.setColor(0x33FFFFFF);
  bg.setStroke(dp(1),0x33FFFFFF);
  t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4460E4CA),bg,null));
  return t;
 }

 private TextView makeTimeText(){
  TextView t=new TextView(this);
  t.setText(formatTime(0));
  t.setTextColor(0xEEFFFFFF);
  t.setTextSize(TypedValue.COMPLEX_UNIT_SP,12);
  t.setFontFeatureSettings("tnum");
  return t;
 }

 private int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
 private static int clamp(int v,int lo,int hi){return Math.max(lo,Math.min(hi,v));}
 private static float clampF(float v,float lo,float hi){return Math.max(lo,Math.min(hi,v));}

 private static String formatTime(int ms){
  int total=Math.max(0,ms/1000);
  int s=total%60,m=(total/60)%60,h=total/3600;
  return h>0?String.format(Locale.US,"%d:%02d:%02d",h,m,s):String.format(Locale.US,"%02d:%02d",m,s);
 }

 /** Allows true Fit / Fill (crop) / Stretch dimensions without VideoView.onMeasure clamping. */
 private static final class ScaledVideoView extends VideoView {
  ScaledVideoView(Context c){super(c);}
  @Override protected void onMeasure(int ws,int hs){
   int w=MeasureSpec.getSize(ws),h=MeasureSpec.getSize(hs);
   if(MeasureSpec.getMode(ws)==MeasureSpec.EXACTLY&&MeasureSpec.getMode(hs)==MeasureSpec.EXACTLY&&w>0&&h>0){
    setMeasuredDimension(w,h);
   }else{
    super.onMeasure(ws,hs);
   }
  }
 }

 /** Minimal crisp vector icons rendered via Canvas with zero resource deps. */
 private static final class IconDrawable extends Drawable {
  static final int BACK=0,PLAY=1,PAUSE=2,REPLAY=3,ORIENT=4,PIP=5,OPEN=6,LOCK=7,UNLOCK=8;
  private int kind;
  private final int size;
  private final Paint stroke=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path path=new Path();
  private final RectF rect=new RectF();
  IconDrawable(int kind,int size){
   this.kind=kind;this.size=size;
   stroke.setColor(Color.WHITE);stroke.setStyle(Paint.Style.STROKE);
   stroke.setStrokeCap(Paint.Cap.ROUND);stroke.setStrokeJoin(Paint.Join.ROUND);
   fill.setColor(Color.WHITE);fill.setStyle(Paint.Style.FILL);
  }
  void setKind(int k){if(kind!=k){kind=k;invalidateSelf();}}
  @Override public int getIntrinsicWidth(){return size;}
  @Override public int getIntrinsicHeight(){return size;}
  @Override public void draw(Canvas c){
   Rect b=getBounds();
   float w=b.width(),h=b.height();
   float s=Math.min(w,h);
   float cx=b.centerX(),cy=b.centerY();
   stroke.setStrokeWidth(Math.max(2f,s*0.09f));
   path.reset();
   switch(kind){
    case BACK:
     path.moveTo(cx+s*0.30f,cy);path.lineTo(cx-s*0.26f,cy);
     path.moveTo(cx-s*0.02f,cy-s*0.26f);path.lineTo(cx-s*0.28f,cy);path.lineTo(cx-s*0.02f,cy+s*0.26f);
     c.drawPath(path,stroke);break;
    case PLAY:
     path.moveTo(cx-s*0.22f,cy-s*0.32f);path.lineTo(cx+s*0.32f,cy);path.lineTo(cx-s*0.22f,cy+s*0.32f);path.close();
     c.drawPath(path,fill);break;
    case PAUSE:
     float bw=s*0.16f,gap=s*0.10f,bh=s*0.32f;
     c.drawRoundRect(cx-gap-bw,cy-bh,cx-gap,cy+bh,bw*0.3f,bw*0.3f,fill);
     c.drawRoundRect(cx+gap,cy-bh,cx+gap+bw,cy+bh,bw*0.3f,bw*0.3f,fill);break;
    case REPLAY:{
     float r=s*0.28f;
     rect.set(cx-r,cy-r,cx+r,cy+r);
     c.drawArc(rect,-15f,285f,false,stroke);
     float ty=cy-r;
     path.moveTo(cx+s*0.14f,ty);path.lineTo(cx-s*0.02f,ty-s*0.12f);path.lineTo(cx-s*0.02f,ty+s*0.12f);path.close();
     c.drawPath(path,fill);break;}
    case ORIENT:{
     float rw=s*0.30f,rh=s*0.22f;
     c.drawRoundRect(cx-rw,cy-rh,cx+rw,cy+rh,s*0.06f,s*0.06f,stroke);
     rect.set(cx-s*0.38f,cy-s*0.38f,cx+s*0.38f,cy+s*0.38f);
     c.drawArc(rect,-65f,45f,false,stroke);
     c.drawArc(rect,115f,45f,false,stroke);break;}
    case PIP:
     c.drawRoundRect(cx-s*0.38f,cy-s*0.28f,cx+s*0.38f,cy+s*0.28f,s*0.07f,s*0.07f,stroke);
     c.drawRoundRect(cx+s*0.02f,cy-s*0.01f,cx+s*0.28f,cy+s*0.18f,s*0.04f,s*0.04f,fill);break;
    case OPEN:
     path.moveTo(cx+s*0.06f,cy-s*0.30f);path.lineTo(cx+s*0.32f,cy-s*0.30f);path.lineTo(cx+s*0.32f,cy-s*0.04f);
     path.moveTo(cx+s*0.30f,cy-s*0.28f);path.lineTo(cx-s*0.04f,cy+s*0.06f);
     path.moveTo(cx-s*0.06f,cy-s*0.26f);path.lineTo(cx-s*0.28f,cy-s*0.26f);path.lineTo(cx-s*0.28f,cy+s*0.28f);
     path.lineTo(cx+s*0.26f,cy+s*0.28f);path.lineTo(cx+s*0.26f,cy+s*0.06f);
     c.drawPath(path,stroke);break;
    case LOCK:
     c.drawRoundRect(cx-s*0.24f,cy-s*0.04f,cx+s*0.24f,cy+s*0.32f,s*0.07f,s*0.07f,stroke);
     rect.set(cx-s*0.16f,cy-s*0.32f,cx+s*0.16f,cy+s*0.02f);
     c.drawArc(rect,180f,180f,false,stroke);break;
    case UNLOCK:
     c.drawRoundRect(cx-s*0.24f,cy-s*0.04f,cx+s*0.24f,cy+s*0.32f,s*0.07f,s*0.07f,stroke);
     rect.set(cx-s*0.16f,cy-s*0.32f,cx+s*0.16f,cy+s*0.02f);
     c.drawArc(rect,180f,140f,false,stroke);break;
   }
  }
  @Override public void setAlpha(int a){stroke.setAlpha(a);fill.setAlpha(a);}
  @Override public void setColorFilter(ColorFilter cf){stroke.setColorFilter(cf);fill.setColorFilter(cf);}
  @SuppressWarnings("deprecation") @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
 }
}
