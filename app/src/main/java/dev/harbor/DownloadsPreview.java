package dev.harbor;

import android.content.Context;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.LruCache;
import android.util.Size;
import android.view.View;
import android.widget.*;
import java.lang.ref.WeakReference;
import java.util.concurrent.Executors;
import java.util.concurrent.Executor;

/** Only decode saved media that has actually appeared on screen. */
final class DownloadsPreview extends ImageView {
 private static final int CACHE_BYTES=4*1024*1024;
 private static final class Cached {
  final Bitmap bitmap;
  final String label;
  Cached(Bitmap bitmap,String label){
   this.bitmap=bitmap;
   this.label=label;
  }
 }
 private static final LruCache<String,Cached> cache=new LruCache<String,Cached>(CACHE_BYTES){
  @Override protected int sizeOf(String key,Cached value){
   return value.bitmap.getByteCount();
  }
 };
 private static final Executor worker=Executors.newFixedThreadPool(2,r->{
  Thread t=new Thread(r,"harbor-preview");
  t.setDaemon(true);
  return t;
 });
 private final WeakReference<DownloadsPreview> self=new WeakReference<>(this);
 private final TextView dimensions;
 private volatile boolean video;
 private volatile Uri uri;
 private volatile boolean requested;
 private volatile int generation;
 DownloadsPreview(Main app,TextView dimensions){
  super(app);
  this.dimensions=dimensions;
 }
 void reset(Main app,boolean video){
  generation++;
  this.video=video;uri=null;requested=false;
  dimensions.setText("");dimensions.setVisibility(GONE);
  setScaleType(ScaleType.FIT_CENTER);
  setColorFilter(app.BLUE);app.pad(this,11,11);app.box(this,app.LINE,12);
  setImageResource(video?R.drawable.ic_play:R.drawable.ic_file);
  setClipToOutline(true);
 }
 private static String cacheKey(Uri uri,int edge){
  return uri.toString()+":"+edge;
 }
 private void apply(Cached hit){
  apply(hit.bitmap,hit.label);
 }
 private void apply(Bitmap image,String text){
  if(image!=null){
   clearColorFilter();setPadding(0,0,0,0);
   setScaleType(ScaleType.CENTER_CROP);setImageBitmap(image);
  }
  if(text!=null&&!text.isEmpty()){dimensions.setText(text);dimensions.setVisibility(VISIBLE);}
 }
 void saved(Uri result){
  if(result!=null&&uri==null&&"content".equals(result.getScheme())){
   uri=result;
   if(getWidth()>=1){
    Cached hit=cache.get(cacheKey(result,Math.min(192,getWidth())));
    if(hit!=null){requested=true;apply(hit);return;}
   }
   invalidate();
  }
 }
 @Override protected void onAttachedToWindow(){
  super.onAttachedToWindow();
  if(uri!=null&&!requested)invalidate();
 }
 @Override protected void onDraw(Canvas c){
  Uri source=uri;
  if(source!=null&&!requested&&isShown()&&getWidth()>=1){
   int edge=Math.min(192,getWidth());
   String key=cacheKey(source,edge);
   Cached hit=cache.get(key);
   if(hit!=null){
    requested=true;
    apply(hit);
   }else{
    requested=true;
    Context app=getContext().getApplicationContext();
    WeakReference<DownloadsPreview> target=self;
    boolean movie=video;
    int gen=generation;
    worker.execute(()->decode(app,target,source,movie,edge,gen,key));
   }
  }
  super.onDraw(c);
 }
 private static void decode(Context app,WeakReference<DownloadsPreview> target,Uri uri,boolean video,int edge,int gen,String key){
  DownloadsPreview v=target.get();
  if(v==null||v.generation!=gen||!uri.equals(v.uri))return;
  Cached cached=cache.get(key);
  Bitmap frame=cached!=null?cached.bitmap:null;
  String metadata=cached!=null?cached.label:"";
  boolean decoded=false;
  if(frame==null){
   if(video){
    try(MediaMetadataRetriever media=new MediaMetadataRetriever()){
     media.setDataSource(app,uri);
     String wStr=media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
     String hStr=media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
     if(wStr!=null&&hStr!=null)try{
      int width=Integer.parseInt(wStr);
      int height=Integer.parseInt(hStr);
      if(width>0&&height>0)metadata=width+" × "+height;
     }catch(NumberFormatException ignored){}
     frame=media.getScaledFrameAtTime(1000000,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,edge,edge);
    }catch(Exception ignored){}
   }
   if(frame==null)try{frame=app.getContentResolver().loadThumbnail(uri,new Size(edge,edge),null);}
   catch(Exception ignored){}
   decoded=frame!=null;
  }
  if(decoded)cache.put(key,new Cached(frame,metadata));
  v=target.get();
  if(v==null||v.generation!=gen||!uri.equals(v.uri))return;
  final Bitmap image=frame;final String text=metadata;
  v.post(()->{
   DownloadsPreview view=target.get();
   if(view==null||view.generation!=gen||!uri.equals(view.uri))return;
   if(!view.isAttachedToWindow()){view.requested=false;return;}
   view.apply(image,text);
  });
 }
}

/** Rolling measured bytes per second; the adjacent text is the accessible equivalent. */
final class DownloadsGraph extends View {
 final long[] points=new long[Transfer.SPEED_SAMPLES];
 final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
 final Path path=new Path();
 int count;
 DownloadsGraph(Main app){
  super(app);
  paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
  paint.setColor(app.MINT);paint.setStrokeWidth(app.dp(2));setVisibility(GONE);
 }
 void setSamples(long[] samples){
  int n=samples==null?0:Math.min(samples.length,points.length);
  if(n>0)System.arraycopy(samples,samples.length-n,points,0,n);
  count=n;
  setVisibility(count>=2?VISIBLE:GONE);
  invalidate();
 }
 void sample(long speed){
  if(count==points.length)System.arraycopy(points,1,points,0,count-1);
  else count++;
  points[count-1]=speed;
  if(count>=2)setVisibility(VISIBLE);
  invalidate();
 }
 void reset(){
  if(count==0)return;
  count=0;setVisibility(GONE);
 }
 @Override protected void onDraw(Canvas c){
  if(count<2)return;
  long peak=1;
  for(int i=0;i<count;i++)peak=Math.max(peak,points[i]);
  float step=getWidth()/(float)(points.length-1),base=getHeight()-paint.getStrokeWidth();
  path.reset();
  for(int i=0;i<count;i++){
   float x=(points.length-count+i)*step,y=base-(base-paint.getStrokeWidth())*points[i]/peak;
   if(i==0)path.moveTo(x,y);else path.lineTo(x,y);
  }
  paint.setStyle(Paint.Style.STROKE);paint.setAlpha(255);c.drawPath(path,paint);
  path.lineTo(getWidth(),getHeight());path.lineTo((points.length-count)*step,getHeight());path.close();
  paint.setStyle(Paint.Style.FILL);paint.setAlpha(38);c.drawPath(path,paint);
 }
}
