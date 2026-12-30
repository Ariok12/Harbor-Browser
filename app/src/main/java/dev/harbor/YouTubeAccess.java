package dev.harbor;

import java.io.*;
import java.net.*;
import java.util.*;

/** Probe the original, unmodified URL with the same request context as the transfer.
 * Never follow a redirect outside the supported provider or retain media bytes. */
final class YouTubeAccess {
 enum Result { OK, DENIED, BUSY, INVALID, NETWORK }
 static boolean supported(String url,boolean audio,boolean hls){
  if(hls)return YouTubeSources.playlist(url);
  return (!audio&&YouTubeSources.height(url)>0)||YouTubeSources.adaptive(url,audio);
 }
 static Result check(String url,boolean audio,boolean hls,String agent,Playback hints){
  try{
   for(int i=0;i<4;i++){
    if(Thread.currentThread().isInterrupted())return Result.INVALID;
    if(!supported(url,audio,hls))return Result.INVALID;
    HttpURLConnection h=Doh.open(new URL(url));
    try{
     h.setConnectTimeout(4000);h.setReadTimeout(4000);h.setUseCaches(false);
     h.setInstanceFollowRedirects(false);
     h.setRequestProperty("User-Agent",agent);
     h.setRequestProperty("Accept-Encoding","identity");
     if(hints!=null)hints.apply(h,url);
     int code=h.getResponseCode();
     if(code==401||code==403)return Result.DENIED;
     if(code==429)return Result.BUSY;
     if(code>=300&&code<400&&h.getHeaderField("Location")!=null){
      url=new URL(new URL(url),h.getHeaderField("Location")).toString();continue;
     }
     if(code!=200&&code!=206)return Result.INVALID;
     if(code==206){
      String range=h.getHeaderField("Content-Range");
      if(hls||range==null||!range.startsWith("bytes 0-"))return Result.INVALID;
     }
     String enc=h.getContentEncoding();
     if(enc!=null&&!"identity".equalsIgnoreCase(enc))return Result.INVALID;
     String type=h.getHeaderField("Content-Type");
     if(type!=null&&(type.toLowerCase(Locale.ROOT).contains("html")||type.toLowerCase(Locale.ROOT).contains("json")))return Result.INVALID;
     byte[] head=new byte[12];
     try(DataInputStream input=new DataInputStream(h.getInputStream())){input.readFully(head);}
     String header=new String(head,java.nio.charset.StandardCharsets.ISO_8859_1);
     if(hls){
      if(header.startsWith("\u00EF\u00BB\u00BF"))header=header.substring(3);
      return header.startsWith("#EXTM3U")?Result.OK:Result.INVALID;
     }
     if(YouTubeSources.webm(url,audio))return head[0]==26&&head[1]==69&&head[2]==(byte)223&&head[3]==(byte)163?Result.OK:Result.INVALID;
     return header.startsWith("ftyp",4)?Result.OK:Result.INVALID;
    }finally{h.disconnect();}
   }
   return Result.INVALID;
  }catch(EOFException e){return Result.INVALID;
  }catch(Exception e){
   android.util.Log.w("HarborNet","YouTube probe "+e.getClass().getSimpleName());
   return Result.NETWORK;
  }
 }
}
