package dev.harbor;

import android.content.Context;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.Size;
import android.view.View;
import android.widget.*;
import java.lang.ref.WeakReference;
import java.util.concurrent.Executors;
import java.util.concurrent.Executor;

/** Only decode saved media that has actually appeared on screen. */
final class DownloadsPreview extends ImageView {
 private static final Executor worker=Executors.newSingleThreadExecutor();
 private final WeakReference<DownloadsPreview> self=new WeakReference<>(this);
 private final TextView dimensions;
 private final boolean video;
 private Uri uri;
 private boolean requested;
 DownloadsPreview(Main app,boolean video,TextView dimensions){
  super(app);
  this.video=video;this.dimensions=dimensions;
  setImageResource(video?R.drawable.ic_play:R.drawable.ic_file);
  setColorFilter(app.BLUE);app.pad(this,11,11);app.box(this,app.LINE,12);
  setClipToOutline(true);
 }
 void saved(Uri result){
  if(result!=null&&uri==null&&"content".equals(result.getScheme())){
   uri=result;invalidate();
  }
 }
 @Override protected void onDraw(Canvas c){
  super.onDraw(c);
  if(uri==null||requested||!isShown()||getWidth()<1)return;
  requested=true;
  Context app=getContext().getApplicationContext();
  WeakReference<DownloadsPreview> target=self;
  Uri source=uri;boolean movie=video;
  int edge=Math.min(192,getWidth());
  worker.execute(()->decode(app,target,source,movie,edge));
 }
 private static void decode(Context app,WeakReference<DownloadsPreview> target,Uri uri,boolean video,int edge){
  if(target.get()==null)return;
  Bitmap frame=null;String metadata="";
  if(video){
   try(MediaMetadataRetriever media=new MediaMetadataRetriever()){
    media.setDataSource(app,uri);
    int width=Integer.parseInt(media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
    int height=Integer.parseInt(media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
    if(width>0&&height>0)metadata=width+" × "+height;
    frame=media.getScaledFrameAtTime(1000000,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,edge,edge);
   }catch(Exception ignored){}
  }
  if(frame==null)try{frame=app.getContentResolver().loadThumbnail(uri,new Size(edge,edge),null);}
  catch(Exception ignored){}
  DownloadsPreview view=target.get();
  if(view==null)return;
  final Bitmap image=frame;final String text=metadata;
  view.post(()->{
   if(!view.isAttachedToWindow())return;
   if(image!=null){
    view.clearColorFilter();view.setPadding(0,0,0,0);
    view.setScaleType(ScaleType.CENTER_CROP);view.setImageBitmap(image);
   }
   if(!text.isEmpty()){view.dimensions.setText(text);view.dimensions.setVisibility(VISIBLE);}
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
