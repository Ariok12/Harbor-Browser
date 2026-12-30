package dev.harbor;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

final class Playlist {
 static class Problem extends IOException {
  Problem(String reason){super(reason);}
 }
 static final class Quality {
  final String url;
  final String label;
  final long bandwidth;
  final int height;
  Quality(String url,long bandwidth,int height){
   this.url=url;this.bandwidth=bandwidth;this.height=height;
   StringBuilder b=new StringBuilder();
   if(height>0)b.append(height).append('p');
   if(bandwidth>0){
    if(b.length()>0)b.append(" · ");
    if(bandwidth>=1000000L)b.append(String.format(Locale.US,"%.1f Mbps",bandwidth/1000000.0));
    else if(bandwidth>=1000L)b.append(String.format(Locale.US,"%d kbps",Math.round(bandwidth/1000.0)));
    else b.append(bandwidth).append(" bps");
   }
   this.label=b.length()>0?b.toString():"Standard";
  }
 }
 static final class Key {
  final String uri;
  final byte[] iv;
  final long sequence;
  Key(String uri,byte[] iv,long sequence){this.uri=uri;this.iv=iv;this.sequence=sequence;}
 }
 private static final class Attr {
  final String value;
  final boolean quoted;
  Attr(String value,boolean quoted){this.value=value;this.quoted=quoted;}
 }
 static final Pattern BANDWIDTH=Pattern.compile("(?:^|,)BANDWIDTH=(\\d+)(?:,|$)");
 static final Pattern RESOLUTION=Pattern.compile("(?:^|,)RESOLUTION=(\\d+)x(\\d+)(?:,|$)");
 static final int MAX_PLAYLIST_BYTES=2097152;
 final List<String> segments=new ArrayList<>();
 final List<Key> segmentKeys=new ArrayList<>();
 long mediaSequence;
 boolean hasKeys;
 String variant;
 final List<String> renditions=new ArrayList<>();
 final List<Quality> qualities=new ArrayList<>();
 String init;
 static final Pattern MAP=Pattern.compile("#EXT-X-MAP:URI=\"([^\"]+)\"");
 private static final Set<String> KEY_ATTRS=new HashSet<>(Arrays.asList(
  "METHOD","URI","IV","KEYFORMAT","KEYFORMATVERSIONS"));
 private static final Pattern ATTR_NAME=Pattern.compile("[A-Z0-9-]+");
 private static final Pattern HEX_IV=Pattern.compile("0[xX][0-9a-fA-F]{32}");
 private static final Pattern SAFE_METHOD=Pattern.compile("[A-Za-z0-9_-]{1,32}");
 private static Map<String,Attr> parseKeyAttrs(String attrs){
  if(attrs.isEmpty()||attrs.charAt(0)==','||attrs.charAt(attrs.length()-1)==',')return null;
  Map<String,Attr> out=new LinkedHashMap<>();
  int i=0,n=attrs.length();
  while(i<n){
   int eq=attrs.indexOf('=',i);
   if(eq<=i)return null;
   String name=attrs.substring(i,eq);
   if(!ATTR_NAME.matcher(name).matches()||!KEY_ATTRS.contains(name)||out.containsKey(name))return null;
   int v=eq+1;
   if(v>=n)return null;
   if(attrs.charAt(v)=='"'){
    int end=attrs.indexOf('"',v+1);
    if(end<0)return null;
    String value=attrs.substring(v+1,end);
    if(value.indexOf('\r')>=0||value.indexOf('\n')>=0)return null;
    i=end+1;
    if(i<n){
     if(attrs.charAt(i)!=',')return null;
     i++;
     if(i>=n)return null;
    }
    out.put(name,new Attr(value,true));
   }else{
    int comma=attrs.indexOf(',',v);
    String value;
    if(comma<0){value=attrs.substring(v);i=n;}
    else{value=attrs.substring(v,comma);i=comma+1;if(i>=n)return null;}
    if(value.isEmpty()||value.indexOf('"')>=0)return null;
    for(int c=0;c<value.length();c++)if(Character.isWhitespace(value.charAt(c)))return null;
    out.put(name,new Attr(value,false));
   }
  }
  return out;
 }
 private static byte[] parseIv(String raw){
  if(!HEX_IV.matcher(raw).matches())return null;
  byte[] iv=new byte[16];
  for(int i=0;i<16;i++){
   int hi=Character.digit(raw.charAt(2+i*2),16);
   int lo=Character.digit(raw.charAt(3+i*2),16);
   iv[i]=(byte)((hi<<4)|lo);
  }
  return iv;
 }
 double duration;
 static String resolve(String base,String reference)throws Problem{
  try{
   URI u=reference.startsWith("?")?URI.create(base.split("[?#]",2)[0]+reference):new URL(new URL(base),reference).toURI();
   if(!"https".equalsIgnoreCase(u.getScheme())||u.getHost()==null||u.getRawUserInfo()!=null||
      u.getPort()>65535||u.toString().length()>8192)throw new Exception();
   return u.toString();
  }catch(Exception e){throw new Problem("Invalid or insecure stream link");}
 }
 static Playlist parse(String base,String text)throws Problem{
  Playlist p=new Playlist();
  boolean ended=false,master=false,hasMediaSequence=false;
  long best=-1;
  String variant=null,activeKeyUri=null;
  byte[] activeKeyIv=null;
  double seconds=-1;
  Map<String,Quality> seen=new LinkedHashMap<>();
  String[] lines=text.replaceFirst("^\uFEFF","").split("\\r?\\n");
  if(lines.length==0||!lines[0].trim().equals("#EXTM3U"))throw new Problem("Expected an HLS playlist");
  for(String raw:lines){
   String l=raw.trim();
   if(l.isEmpty())continue;
   if(l.equals("#EXT-X-MEDIA-SEQUENCE")||l.startsWith("#EXT-X-MEDIA-SEQUENCE:")){
    if(l.equals("#EXT-X-MEDIA-SEQUENCE")||hasMediaSequence||master||ended||!p.segments.isEmpty()||seconds>=0)
     throw new Problem("Invalid media sequence");
    String seq=l.substring("#EXT-X-MEDIA-SEQUENCE:".length());
    if(!seq.matches("[0-9]+"))throw new Problem("Invalid media sequence");
    try{
     p.mediaSequence=Long.parseLong(seq);
     if(p.mediaSequence<0)throw new NumberFormatException();
    }catch(NumberFormatException e){throw new Problem("Invalid media sequence");}
    hasMediaSequence=true;
   }else if(l.equals("#EXT-X-KEY")||l.equals("#EXT-X-SESSION-KEY")){
    throw new Problem("Encrypted streams are unsupported");
   }else if(l.startsWith("#EXT-X-KEY:")||l.startsWith("#EXT-X-SESSION-KEY:")){
    boolean sessionKey=l.startsWith("#EXT-X-SESSION-KEY:");
    Map<String,Attr> attrs=parseKeyAttrs(l.substring(l.indexOf(':')+1));
    if(attrs==null)throw new Problem("Encrypted streams are unsupported");
    Attr methodAttr=attrs.get("METHOD");
    if(methodAttr==null||methodAttr.quoted)throw new Problem("Encrypted streams are unsupported");
    String method=methodAttr.value;
    if("NONE".equals(method)){
     if(attrs.size()!=1)throw new Problem("Encrypted streams are unsupported");
     activeKeyUri=null;
     activeKeyIv=null;
    }else if("AES-128".equals(method)){
     if(sessionKey||master||ended||seconds>=0)
      throw new Problem("Encrypted streams are unsupported (AES-128)");
     Attr uriAttr=attrs.get("URI");
     if(uriAttr==null||!uriAttr.quoted||uriAttr.value.isEmpty())
      throw new Problem("Invalid encryption key");
     String resolvedUri=resolve(base,uriAttr.value);
     byte[] decodedIv=null;
     Attr ivAttr=attrs.get("IV");
     if(ivAttr!=null){
      if(ivAttr.quoted)throw new Problem("Invalid encryption key");
      decodedIv=parseIv(ivAttr.value);
      if(decodedIv==null)throw new Problem("Invalid encryption key");
     }
     Attr keyFormat=attrs.get("KEYFORMAT");
     if(keyFormat!=null&&(!keyFormat.quoted||!"identity".equals(keyFormat.value)))
      throw new Problem("Invalid encryption key");
     Attr keyFormatVersions=attrs.get("KEYFORMATVERSIONS");
     if(keyFormatVersions!=null&&(!keyFormatVersions.quoted||!"1".equals(keyFormatVersions.value)))
      throw new Problem("Invalid encryption key");
     activeKeyUri=resolvedUri;
     activeKeyIv=decodedIv;
     p.hasKeys=true;
    }else{
     String detail=SAFE_METHOD.matcher(method).matches()?" ("+method+")":"";
     throw new Problem("Encrypted streams are unsupported"+detail);
    }
   }else if(l.startsWith("#EXT-X-MAP:")){
    if(activeKeyUri!=null)throw new Problem("Encrypted initialization segment unsupported");
    Matcher map=MAP.matcher(l);
    if(!map.matches()||p.init!=null||master||ended||!p.segments.isEmpty())
     throw new Problem("Needs one complete MP4 initialization file");
    p.init=resolve(base,map.group(1));
   }else if(l.startsWith("#EXT-X-BYTERANGE:")||
     l.equals("#EXT-X-DISCONTINUITY")||l.startsWith("#EXT-X-GAP")||
     l.startsWith("#EXT-X-PART:")||l.startsWith("#EXT-X-I-FRAMES-ONLY")){
    throw new Problem("Unsupported segmented format");
   }else if(l.startsWith("#EXT-X-STREAM-INF:")){
    if(variant!=null||p.init!=null||seconds>=0||p.hasKeys)throw new Problem("Invalid variant playlist");
    master=true;variant=l.substring(l.indexOf(':')+1);
   }else if(l.startsWith("#EXTINF:")){
    if(seconds>=0||master||ended)throw new Problem("Invalid segment description");
    try{
     seconds=Double.parseDouble(l.substring(8).split(",",2)[0]);
     if(!Double.isFinite(seconds)||seconds<=0)throw new NumberFormatException();
    }catch(Exception e){throw new Problem("Invalid segment duration");}
   }else if(l.equals("#EXT-X-ENDLIST"))ended=true;
   else if(!l.startsWith("#")){
    if(variant!=null){
     String info=variant;variant=null;
     if(info.contains("AUDIO=")||info.contains("VIDEO="))continue;
     if(info.contains("CODECS=")&&!info.toLowerCase(Locale.ROOT).contains("avc1"))continue;
     Matcher m=BANDWIDTH.matcher(info);
     long rank=0;
     if(m.find())try{rank=Long.parseLong(m.group(1));}catch(NumberFormatException ignored){}
     Matcher rm=RESOLUTION.matcher(info);
     int height=0;
     if(rm.find())try{height=Integer.parseInt(rm.group(2));}catch(NumberFormatException ignored){}
     String child=resolve(base,l);
     if(rank>best){p.variant=child;best=rank;p.renditions.add(0,child);}
     else p.renditions.add(child);
     Quality q=new Quality(child,rank,height);
     Quality prev=seen.get(child);
     if(prev==null||q.height>prev.height||(q.height==prev.height&&q.bandwidth>prev.bandwidth))
      seen.put(child,q);
    }else{
     if(master||seconds<0||ended)throw new Problem("Invalid playlist structure");
     if(p.segments.size()>=10000)throw new Problem("More than 10,000 segments");
     String segment=resolve(base,l);
     String path=URI.create(segment).getPath().toLowerCase(Locale.ROOT);
     if(p.init==null&&(path.endsWith(".m4s")||path.endsWith(".mp4")))
      throw new Problem("Missing MP4 initialization file");
     if(p.mediaSequence>Long.MAX_VALUE-p.segments.size())throw new Problem("Invalid media sequence");
     p.segmentKeys.add(activeKeyUri==null?null:new Key(activeKeyUri,activeKeyIv,p.mediaSequence+p.segments.size()));
     p.segments.add(segment);p.duration+=seconds;seconds=-1;
     if(!Double.isFinite(p.duration))throw new Problem("Invalid playlist duration");
    }
   }
  }
  if(master){
   if(variant!=null||p.variant==null||!p.segments.isEmpty())throw new Problem("Needs a combined H.264 stream");
   p.qualities.addAll(seen.values());
   p.qualities.sort((a,b)->{
    int h=Integer.compare(b.height,a.height);
    return h!=0?h:Long.compare(b.bandwidth,a.bandwidth);
   });
  }else if(!ended||p.segments.isEmpty()||seconds>=0)throw new Problem("Live or unfinished playlist");
  return p;
 }
 static List<Quality> probeQualities(String url,String agent,Playback playback){
  if(url==null)return Collections.emptyList();
  try{
   String current=resolve(url,url);
   for(int hop=0;hop<=5;hop++){
    HttpURLConnection h=Doh.open(new URL(current));
    try{
     h.setConnectTimeout(8000);h.setReadTimeout(10000);h.setInstanceFollowRedirects(false);
     if(agent!=null)h.setRequestProperty("User-Agent",agent);
     h.setRequestProperty("Accept-Encoding","identity");
     if(playback!=null)playback.apply(h,current);
     h.setUseCaches(false);
     int status=h.getResponseCode();
     if(status>=300&&status<400){
      String loc=h.getHeaderField("Location");
      if(loc==null)return Collections.emptyList();
      current=resolve(current,loc);
      continue;
     }
     if(status!=200)return Collections.emptyList();
     String enc=h.getContentEncoding();
     if(enc!=null&&!enc.equalsIgnoreCase("identity"))return Collections.emptyList();
     long length=h.getContentLengthLong();
     if(length>MAX_PLAYLIST_BYTES)return Collections.emptyList();
     ByteArrayOutputStream out=new ByteArrayOutputStream();
     long count=0;
     try(InputStream in=h.getInputStream()){
      byte[] buf=new byte[8192];int n;
      while((n=in.read(buf))!=-1){
       count+=n;
       if(count>MAX_PLAYLIST_BYTES)return Collections.emptyList();
       out.write(buf,0,n);
      }
     }
     if(count==0||(length>=0&&length!=count))return Collections.emptyList();
     Playlist p=parse(current,new String(out.toByteArray(),StandardCharsets.UTF_8));
     return p.variant==null?Collections.emptyList():p.qualities;
    }finally{
     h.disconnect();
    }
   }
   return Collections.emptyList();
  }catch(Exception ignored){
   return Collections.emptyList();
  }
 }
}
