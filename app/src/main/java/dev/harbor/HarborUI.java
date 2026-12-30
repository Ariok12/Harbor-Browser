package dev.harbor;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.*;
import android.content.res.ColorStateList;
import android.view.*;
import android.widget.*;

abstract class HarborUI extends Activity {
 static final int HERO_TEXT=0xfff5faff;
 static final String[] MODES={"Dark","AMOLED","Light"};
 static final String[] ACCENTS={"Mint","Sky","Iris","Peach"};
 static final int[] NIGHT={0xff69e7c5,0xff8bcaff,0xffcab3ff,0xffffb88f};
 static final int[] DAY={0xff006a5d,0xff125b9b,0xff633ca0,0xff943d13};
 int BG,CARD,INK,MINT,WHITE,MUTE,LINE,TEAL,BLUE,WARN;
 int mode,accent;
 @Override protected void onCreate(android.os.Bundle state){
  android.content.SharedPreferences prefs=getSharedPreferences("appearance",0);
  palette(prefs.getInt("mode",0),prefs.getInt("accent",0));
  super.onCreate(state);
 }
 private void palette(int theme,int tint){
  mode=theme>=0&&theme<MODES.length?theme:0;
  accent=tint>=0&&tint<ACCENTS.length?tint:0;
  boolean light=mode==2,black=mode==1;
  setTheme(light?R.style.HarborLight:black?R.style.HarborBlack:R.style.Harbor);
  BG=light?0xfff2f6fa:black?Color.BLACK:0xff0b1624;
  CARD=light?0xffffffff:black?0xff101316:0xff16273a;
  LINE=light?0xffdce6ee:black?0xff24292e:0xff293d53;
  WHITE=light?0xff122438:0xfff2f7ff;
  MUTE=light?0xff455b70:0xffacc0d7;
  BLUE=light?0xff165791:0xff95caff;
  MINT=(light?DAY:NIGHT)[accent];
  INK=light?0xfffbfdff:0xff0b2331;
  WARN=light?0xff943e12:0xffffc286;
  TEAL=Color.rgb((Color.red(MINT)+5*Color.red(BG))/6,
    (Color.green(MINT)+5*Color.green(BG))/6,(Color.blue(MINT)+5*Color.blue(BG))/6);
 }
 @SuppressWarnings("deprecation")
 final void bars(){
  Window window=getWindow();
  window.setBackgroundDrawable(new ColorDrawable(BG));
  if(android.os.Build.VERSION.SDK_INT<35){
   window.setStatusBarColor(BG);window.setNavigationBarColor(BG);
  }
  if(android.os.Build.VERSION.SDK_INT>=30){
   WindowInsetsController bars=window.getInsetsController();
   int mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
   if(bars!=null)bars.setSystemBarsAppearance(mode==2?mask:0,mask);
  }else{
   int mask=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
   View decor=window.getDecorView();int old=decor.getSystemUiVisibility();
   decor.setSystemUiVisibility(mode==2?old|mask:old&~mask);
  }
 }
 private int[] colors(){return new int[]{BG,CARD,INK,MINT,WHITE,MUTE,LINE,TEAL,BLUE,WARN};}
 void applyPalette(int theme,int tint){
  if(mode==theme&&accent==tint)return;
  int[] from=colors();
  palette(theme,tint);
  getSharedPreferences("appearance",0).edit().putInt("mode",mode).putInt("accent",accent).apply();
  bars();
  // Keep live WebViews, private tabs, pending edits and running downloads attached.
  repaint(findViewById(android.R.id.content),from,colors());
 }
 private static int map(int c,int[] from,int[] to){
  for(int i=0;i<from.length;i++)if(from[i]==c)return to[i];
  return c;
 }
 void tintSwitch(Switch s){
  int[][] states={{android.R.attr.state_checked},{}};
  s.setThumbTintList(new ColorStateList(states,new int[]{MINT,MUTE}));
  s.setTrackTintList(new ColorStateList(states,new int[]{(MINT&0x00ffffff)|0x66000000,LINE}));
 }
 private void repaint(View v,int[] from,int[] to){
  if(v==null||v instanceof android.webkit.WebView)return;
  Drawable bg=v.getBackground();
  if(bg instanceof ColorDrawable){
   int c=((ColorDrawable)bg).getColor();
   if(map(c,from,to)!=c)v.setBackgroundColor(map(c,from,to));
  }
  if(bg instanceof RippleDrawable&&((RippleDrawable)bg).getNumberOfLayers()>0)
   bg=((RippleDrawable)bg).getDrawable(0);
  if(bg instanceof GradientDrawable){
   GradientDrawable g=(GradientDrawable)bg;
   if(g.getColor()!=null){
    int c=g.getColor().getDefaultColor();
    if(map(c,from,to)!=c)g.setColor(map(c,from,to));
   }
  }
  if(v instanceof Switch)tintSwitch((Switch)v);
  else if(v instanceof TextView){
   TextView t=(TextView)v;int c=t.getCurrentTextColor(),h=t.getCurrentHintTextColor();
   if(map(c,from,to)!=c)t.setTextColor(map(c,from,to));
   if(map(h,from,to)!=h)t.setHintTextColor(map(h,from,to));
   for(Drawable d:t.getCompoundDrawables())if(d!=null&&v.getBackground() instanceof RippleDrawable)d.setTint(t.getCurrentTextColor());
  }else if(v instanceof ImageView){
   ImageView img=(ImageView)v;
   if(img.getColorFilter() instanceof PorterDuffColorFilter){
    for(int i=0;i<from.length;i++)if(img.getColorFilter().equals(new PorterDuffColorFilter(from[i],PorterDuff.Mode.SRC_ATOP))){
     img.setColorFilter(to[i]);break;
    }
   }
  }
  if(v instanceof ViewGroup){
   ViewGroup group=(ViewGroup)v;
   for(int i=0;i<group.getChildCount();i++)repaint(group.getChildAt(i),from,to);
  }
  v.invalidate();
 }
 int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
 LinearLayout layout(boolean vertical){
  LinearLayout l=new LinearLayout(this);
  l.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
  l.setGravity(vertical?Gravity.TOP:Gravity.CENTER_VERTICAL);
  return l;
 }
 void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
 void gap(LinearLayout l,int n){
  boolean col=l.getOrientation()==LinearLayout.VERTICAL;
  l.addView(new Space(this),col?1:dp(n),col?dp(n):1);
 }
 void flex(LinearLayout row,View v){row.addView(v,new LinearLayout.LayoutParams(0,-2,1));}
 void fill(LinearLayout col,View v){col.addView(v,new LinearLayout.LayoutParams(-1,0,1));}
 void box(View v,int color,int r){
  GradientDrawable d=new GradientDrawable();d.setCornerRadius(dp(r));d.setColor(color);
  v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x35b6e7ff),d,null));
 }
 void tap(View v,Runnable task){v.setFocusable(true);v.setOnClickListener(x->task.run());}
 TextView txt(String s,int size,int color){
  TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);
  v.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
  return v;
 }
 TextView bold(String s,int size,int color){
  TextView v=txt(s,size,color);v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return v;
 }
 TextView button(String s,boolean primary,Runnable run){
  TextView v=bold(s,15,primary?INK:MINT);v.setMinHeight(dp(48));
  pad(v,10,9);v.setGravity(Gravity.CENTER);box(v,primary?MINT:LINE,14);tap(v,run);return v;
 }
 ImageView icon(int id,int color){
  ImageView v=new ImageView(this);v.setImageResource(id);v.setColorFilter(color);return v;
 }
 ImageView tool(LinearLayout row,int id,String desc,Runnable run){
  ImageView v=icon(id,WHITE);v.setContentDescription(desc);pad(v,12,12);
  box(v,0,16);tap(v,run);row.addView(v,dp(48),dp(48));return v;
 }
 LinearLayout card(LinearLayout parent){
  LinearLayout l=layout(true);pad(l,16,14);box(l,CARD,20);parent.addView(l,-1,-2);return l;
 }
 void divider(LinearLayout parent){
  View v=new View(this);v.setBackgroundColor(LINE);parent.addView(v,-1,Math.max(1,dp(1)));
 }
 TextView heading(LinearLayout parent,String text){
  TextView v=bold(text,29,WHITE);v.setAccessibilityHeading(true);parent.addView(v);gap(parent,16);return v;
 }
 void section(LinearLayout parent,String text){
  gap(parent,18);TextView v=bold(text,14,MINT);
  v.setAccessibilityHeading(true);parent.addView(v);gap(parent,9);
 }
 ScrollView scroll(LinearLayout body){
  ScrollView sc=new ScrollView(this);sc.setClipToPadding(false);sc.addView(body,-1,-2);
  pad(body,18,18);return sc;
 }
 void note(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
 // A scalable harbor scene. Keep the left side open for the title.
 class Coast extends View {
  final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
  final Path path=new Path();
  final Path clip=new Path();
  LinearGradient sky;
  int skyW=-1,skyH=-1;
  Coast(){super(HarborUI.this);}
  @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
   super.onSizeChanged(w,h,oldw,oldh);
   if(w!=skyW||h!=skyH||sky==null){
    skyW=w;skyH=h;
    sky=new LinearGradient(0,0,320,165,0xff122e48,0xff28767e,Shader.TileMode.CLAMP);
   }
  }
  void shape(Canvas c,int color,float... points){
   path.reset();path.moveTo(points[0],points[1]);
   for(int i=2;i<points.length;i+=2)path.lineTo(points[i],points[i+1]);
   path.close();p.setColor(color);c.drawPath(path,p);
  }
  protected void onDraw(Canvas c){
   float w=getWidth(),h=getHeight();
   clip.reset();clip.addRoundRect(0,0,w,h,dp(24),dp(24),Path.Direction.CW);
   c.clipPath(clip);c.scale(w/340,h/170);
   p.setShader(sky);
   c.drawRect(0,0,340,170,p);p.setShader(null);
   p.setColor(0xffffd49a);c.drawCircle(275,54,28,p);
   shape(c,0xff306277,132,110,208,76,226,83,272,64,340,95,340,121);
   shape(c,0xff133b52,0,93,36,104,82,99,151,115,225,98,271,88,310,71,340,78,340,170,0,170);
   shape(c,0xff146375,0,113,340,106,340,170,0,170);
   shape(c,0xff1c8d92,0,135,340,115,340,126,0,162);
   shape(c,0xff0f4057,0,152,340,130,340,170,0,170);
   shape(c,0xff11314b,183,115,290,115,274,129,207,129);
   shape(c,NIGHT[accent],187,112,242,24,242,112);
   shape(c,HERO_TEXT,247,44,282,112,247,112);
   shape(c,0xff0b6370,194,112,242,24,213,112);
   shape(c,0xff98ebd6,201,136,269,134,246,138);
   shape(c,0xff7acacd,90,144,181,138,145,143);
   shape(c,0xff7acacd,272,148,330,140,313,145);
   shape(c,HERO_TEXT,166,42,176,45,184,39,176,49);
   shape(c,HERO_TEXT,183,28,190,30,196,26,190,34);
  }
 }
}
