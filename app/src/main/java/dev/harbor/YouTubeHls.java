package dev.harbor;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import static dev.harbor.Playlist.Problem;

/** Supply yt-dlp only the validated finite playlist, with no keys or external directives. */
final class YouTubeHls {
 static String load(String url,String agent)throws IOException{
  for(int i=0;i<4&&YouTubeSources.playlist(url);i++){
   if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
   HttpURLConnection h=Doh.open(new URL(url));
   try{
    h.setInstanceFollowRedirects(false);h.setUseCaches(false);
    h.setConnectTimeout(6000);h.setReadTimeout(8000);
    h.setRequestProperty("Accept-Encoding","identity");
    String safe=YouTubeCatalog.safeAgent(agent);
    if(safe!=null)h.setRequestProperty("User-Agent",safe);
    int status=h.getResponseCode();
    if(status>=300&&status<400&&h.getHeaderField("Location")!=null){
     url=Playlist.resolve(url,h.getHeaderField("Location"));continue;
    }
    if(status!=200)throw new Problem("Playlist unavailable · refresh the video link");
    String enc=h.getContentEncoding();
    if(enc!=null&&!"identity".equalsIgnoreCase(enc))throw new Problem("Unsupported playlist encoding");
    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
    try(InputStream in=h.getInputStream()){
     byte[] buf=new byte[8192];int n;
     while((n=in.read(buf))>=0){
      if(bytes.size()+n>Playlist.MAX_PLAYLIST_BYTES)throw new Problem("Playlist too large");
      bytes.write(buf,0,n);
     }
    }
    return checked(url,new String(bytes.toByteArray(),StandardCharsets.UTF_8));
   }finally{h.disconnect();}
  }
  throw new Problem("Unsupported playlist location");
 }
 static String media(String link)throws Problem{
  URI uri;
  try{uri=URI.create(link);}catch(IllegalArgumentException e){throw new Problem("Unsupported segment location");}
  String host=uri.getHost();
  if(!"https".equalsIgnoreCase(uri.getScheme())||host==null||uri.getRawUserInfo()!=null
     ||!host.toLowerCase(java.util.Locale.ROOT).endsWith(".googlevideo.com")
     ||(uri.getPort()!=-1&&uri.getPort()!=443)
     ||uri.getRawFragment()!=null||link.indexOf('\\')>=0)throw new Problem("Unsupported segment location");
  return link;
 }
 static String checked(String url,String raw)throws Problem{
  Playlist p=Playlist.parse(url,raw);
  if(p.hasKeys)throw new Problem("Encrypted streams are unsupported");
  for(Playlist.Key key:p.segmentKeys)if(key!=null)throw new Problem("Encrypted streams are unsupported");
  if(p.variant!=null||p.segments.isEmpty())throw new Problem("Expected a complete video playlist");
  double maxDur=1;
  StringBuilder body=new StringBuilder();
  if(p.init!=null)body.append("#EXT-X-MAP:URI=\"").append(media(p.init)).append("\"\n");
  int i=0;
  for(String line:raw.split("\n")){
   line=line.trim();
   if(line.startsWith("#EXTINF:")){
    String inf=line.split(",",2)[0];
    try{double d=Double.parseDouble(inf.substring(8).trim());if(d>maxDur)maxDur=d;}catch(NumberFormatException ignored){}
    body.append(inf).append(",\n").append(media(p.segments.get(i++))).append('\n');
    if(body.length()>Playlist.MAX_PLAYLIST_BYTES)throw new Problem("Playlist too large");
   }
  }
  int target=(int)Math.max(1,Math.ceil(maxDur));
  StringBuilder out=new StringBuilder("#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:").append(target).append("\n#EXT-X-PLAYLIST-TYPE:VOD\n");
  out.append(body).append("#EXT-X-ENDLIST\n");
  if(out.length()>Playlist.MAX_PLAYLIST_BYTES)throw new Problem("Playlist too large");
  return out.toString();
 }
}