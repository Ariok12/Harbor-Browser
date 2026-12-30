package dev.harbor;

import java.util.Arrays;

/** Offline HLS checks. Compile with Playlist.java and run dev.harbor.CheckPlaylist. */
public final class CheckPlaylist {
 private static final String BASE="https://media.example.org/dir/playlist.m3u8?session=old";
 private static final String HEADER="#EXTM3U\n";
 private static final String END="#EXT-X-ENDLIST\n";
 private static final String SEG="#EXTINF:2.5,clip one\nclip.ts\n";
 private static int checks;

 private static void check(boolean success,String description){
  if(!success)throw new AssertionError(description);
  checks++;
 }
 private static void reject(String text,String description)throws Exception{
  try{
   Playlist.parse(BASE,text);
   throw new AssertionError("Should reject "+description);
  }catch(Playlist.Problem expected){checks++;}
 }
 public static void main(String[] args)throws Exception{
  String master=HEADER+
   "#EXT-X-STREAM-INF:BANDWIDTH=900,CODECS=\"avc1.42e01e,mp4a.40.2\"\nlow.m3u8\n"+
   "#EXT-X-STREAM-INF:RESOLUTION=1280x720,BANDWIDTH=1800,CODECS=\"avc1.4d401f,mp4a.40.2\"\n../hd/list.m3u8?token=sample\n"+
   "#EXT-X-STREAM-INF:BANDWIDTH=2500,AUDIO=\"en\"\nseparate.m3u8\n"+
   "#EXT-X-STREAM-INF:BANDWIDTH=3300,CODECS=\"hvc1.1.6.L93.B0\"\nhevc.m3u8\n";
  Playlist variants=Playlist.parse(BASE,master);
  check("https://media.example.org/hd/list.m3u8?token=sample".equals(variants.variant),"highest compatible rendition");
  check(variants.segments.isEmpty(),"master contains no segments");
  check(variants.qualities.size()==2,"two compatible qualities");
  check("https://media.example.org/hd/list.m3u8?token=sample".equals(variants.qualities.get(0).url)&&
   variants.qualities.get(0).label.contains("720p"),"720p quality first");
  check("https://media.example.org/dir/low.m3u8".equals(variants.qualities.get(1).url)&&
   !variants.qualities.get(1).label.contains("720p"),"low quality second");
  String resOrder=HEADER+
   "#EXT-X-STREAM-INF:RESOLUTION=1280x720,BANDWIDTH=2400,CODECS=\"avc1.4d401f,mp4a.40.2\"\nhd.m3u8\n"+
   "#EXT-X-STREAM-INF:RESOLUTION=1920x1080,BANDWIDTH=1200,CODECS=\"avc1.640028,mp4a.40.2\"\nfhd.m3u8\n";
  Playlist byRes=Playlist.parse(BASE,resOrder);
  check(byRes.qualities.size()==2,"resolution sort count");
  check("https://media.example.org/dir/fhd.m3u8".equals(byRes.qualities.get(0).url)&&
   byRes.qualities.get(0).label.contains("1080p"),"1080p sorts above 720p despite lower bandwidth");
  check("https://media.example.org/dir/hd.m3u8".equals(byRes.qualities.get(1).url)&&
   byRes.qualities.get(1).label.contains("720p"),"720p sorts below 1080p");
  String child=HEADER+"#EXT-X-TARGETDURATION:3\n#EXT-X-KEY:METHOD=NONE\n"+SEG+
   "#EXTINF:1.25,\n# comment\n/next.ts?token=abc%2Fdef\n"+
   "#EXTINF:2,\nhttps://cdn.example.org/end.ts\n"+END;
  Playlist video=Playlist.parse(variants.variant,"\uFEFF"+child.replace("\n","\r\n"));
  check(video.variant==null,"media playlist");
  check(video.segments.equals(Arrays.asList("https://media.example.org/hd/clip.ts",
   "https://media.example.org/next.ts?token=abc%2Fdef","https://cdn.example.org/end.ts")),"ordered URLs and query handling");
  check(Math.abs(video.duration-5.75)<0.00001,"duration sum");
  check(video.init==null,"no initialization for transport streams");
  check(!video.hasKeys&&video.mediaSequence==0&&video.segmentKeys.size()==3,"unencrypted segment key metadata");
  for(int i=0;i<3;i++)check(video.segmentKeys.get(i)==null,"unencrypted segment key entry "+i);
  String aesDefault=HEADER+"#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n"+SEG+
   "#EXTINF:2,\nb.ts\n#EXTINF:2,\nc.ts\n"+END;
  Playlist enc=Playlist.parse(BASE,aesDefault);
  check(enc.hasKeys&&enc.mediaSequence==0&&enc.segmentKeys.size()==3,"AES-128 default sequence and hasKeys");
  for(int i=0;i<3;i++){
   Playlist.Key k=enc.segmentKeys.get(i);
   check(k!=null&&"https://media.example.org/dir/key.bin".equals(k.uri)&&k.iv==null&&k.sequence==i,
    "AES-128 relative URI, implicit IV, and sequence "+i);
  }
  byte[] expectedIv=new byte[]{0x00,0x11,0x22,0x33,0x44,0x55,0x66,0x77,
   (byte)0x88,(byte)0x99,(byte)0xaa,(byte)0xbb,(byte)0xcc,(byte)0xdd,(byte)0xee,(byte)0xff};
  String aesSeq=HEADER+"#EXT-X-MEDIA-SEQUENCE:42\n"+
   "#EXT-X-KEY:METHOD=AES-128,URI=\"../keys/k.bin?t=1\",IV=0x00112233445566778899aabbccddeeff,KEYFORMAT=\"identity\",KEYFORMATVERSIONS=\"1\"\n"+
   SEG+"#EXTINF:2,\nb.ts\n#EXTINF:2,\nc.ts\n"+END;
  Playlist encSeq=Playlist.parse(BASE,aesSeq);
  check(encSeq.hasKeys&&encSeq.mediaSequence==42&&encSeq.segmentKeys.size()==3,"AES-128 media sequence 42");
  for(int i=0;i<3;i++){
   Playlist.Key k=encSeq.segmentKeys.get(i);
   check(k!=null&&"https://media.example.org/keys/k.bin?t=1".equals(k.uri)&&
    Arrays.equals(expectedIv,k.iv)&&k.sequence==42L+i,"AES-128 explicit 0x IV and sequence "+(42+i));
  }
  String aesUpper=HEADER+
   "#EXT-X-KEY:METHOD=AES-128,URI=\"https://cdn.example.org/k?a=1,METHOD=NONE\",IV=0X00112233445566778899AABBCCDDEEFF\n"+
   SEG+END;
  Playlist encUpper=Playlist.parse(BASE,aesUpper);
  check(encUpper.hasKeys&&encUpper.segmentKeys.size()==1,"AES-128 uppercase 0X IV and quoted comma URI");
  Playlist.Key ku=encUpper.segmentKeys.get(0);
  check(ku!=null&&"https://cdn.example.org/k?a=1,METHOD=NONE".equals(ku.uri)&&
   Arrays.equals(expectedIv,ku.iv)&&ku.sequence==0,"AES-128 explicit 0X IV bytes and URI");
  String rotate=HEADER+
   "#EXT-X-KEY:METHOD=AES-128,URI=\"k0.bin\"\n"+SEG+
   "#EXT-X-KEY:METHOD=NONE\n#EXTINF:2,\nplain.ts\n"+
   "#EXT-X-KEY:METHOD=AES-128,URI=\"k2.bin\",IV=0x00112233445566778899aabbccddeeff\n#EXTINF:2,\nenc2.ts\n"+END;
  Playlist rot=Playlist.parse(BASE,rotate);
  check(rot.hasKeys&&rot.mediaSequence==0&&rot.segmentKeys.size()==3,"key rotation count and hasKeys");
  check(rot.segmentKeys.get(0)!=null&&"https://media.example.org/dir/k0.bin".equals(rot.segmentKeys.get(0).uri)&&
   rot.segmentKeys.get(0).iv==null&&rot.segmentKeys.get(0).sequence==0,"rotation segment 0 encrypted");
  check(rot.segmentKeys.get(1)==null,"rotation segment 1 unencrypted");
  check(rot.segmentKeys.get(2)!=null&&"https://media.example.org/dir/k2.bin".equals(rot.segmentKeys.get(2).uri)&&
   Arrays.equals(expectedIv,rot.segmentKeys.get(2).iv)&&rot.segmentKeys.get(2).sequence==2,"rotation segment 2 re-encrypted");
  String map="#EXT-X-MAP:URI=\"../segments/init.mp4?k=1,2\"\n";
  String fragments="#EXTINF:2,\n../segments/a.m4s\n#EXTINF:2,\nb.mp4?p=2\n";
  Playlist fmp4=Playlist.parse(BASE,HEADER+map+fragments+END);
  check("https://media.example.org/segments/init.mp4?k=1,2".equals(fmp4.init),"relative init URL");
  check(fmp4.segments.equals(Arrays.asList("https://media.example.org/segments/a.m4s",
    "https://media.example.org/dir/b.mp4?p=2"))&&fmp4.duration==4,"ordered MP4 fragments");
  reject(HEADER+fragments+END,"missing MP4 init");
  reject(HEADER+map+map+fragments+END,"duplicate init");
  reject(HEADER+SEG+map+fragments+END,"late init");
  reject(HEADER+"#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n"+map+fragments+END,"AES-128 key before init map");
  reject(HEADER+map+fragments,"live MP4");
  reject(HEADER+map+"#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"key\"\n"+fragments+END,"encrypted MP4");
  reject(HEADER+map+"#EXT-X-BYTERANGE:300@0\n"+fragments+END,"MP4 byte range");
  reject(HEADER+map+master.substring(HEADER.length()),"master with initialization");
  reject(HEADER+SEG+"#EXTINF:2,\n"+SEG+END,"duplicate duration");
  for(String tag:new String[]{"URI=\"http://other.example/init\"","URI=\"\"","URI=unquoted",
   "URI=\"init.mp4\",BYTERANGE=\"200@0\"","BYTERANGE=\"200@0\",URI=\"init.mp4\""})
   reject(HEADER+"#EXT-X-MAP:"+tag+"\n"+fragments+END,"invalid init: "+tag);
  reject("<html>sign in</html>","non-playlist");
  reject(HEADER+SEG,"live or unfinished");
  reject(HEADER+END,"empty");
  reject(HEADER+SEG+"#EXTINF:3,\n"+END,"missing segment");
  reject(HEADER+"clip.ts\n"+END,"missing duration");
  reject(HEADER+SEG+END+SEG,"segment after end");
  reject(HEADER+"#EXT-X-STREAM-INF:BANDWIDTH=100,AUDIO=\"a\"\nv.m3u8\n","separate audio");
  reject(HEADER+"#EXT-X-SESSION-KEY:METHOD=SAMPLE-AES,URI=\"key\"\n"+master.substring(HEADER.length()),"session key");
  reject(HEADER+"#EXT-X-SESSION-KEY:METHOD=AES-128,URI=\"key.bin\"\n"+master.substring(HEADER.length()),"AES-128 session key on master");
  reject(HEADER+"#EXT-X-SESSION-KEY:METHOD=AES-128,URI=\"key.bin\"\n"+SEG+END,"AES-128 session key on media");
  reject(HEADER+"#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n"+master.substring(HEADER.length()),"AES-128 key on master");
  reject(HEADER+"#EXT-X-KEY\n"+SEG+END,"bare EXT-X-KEY");
  reject(HEADER+"#EXT-X-MEDIA-SEQUENCE\n"+SEG+END,"bare EXT-X-MEDIA-SEQUENCE");
  reject(HEADER+"#EXT-X-MEDIA-SEQUENCE:1\n#EXT-X-MEDIA-SEQUENCE:2\n"+SEG+END,"duplicate EXT-X-MEDIA-SEQUENCE");
  reject(HEADER+"#EXT-X-MEDIA-SEQUENCE:-1\n"+SEG+END,"negative EXT-X-MEDIA-SEQUENCE");
  reject(HEADER+"#EXT-X-MEDIA-SEQUENCE:9223372036854775808\n"+SEG+END,"overflow EXT-X-MEDIA-SEQUENCE");
  reject(HEADER+SEG+"#EXT-X-MEDIA-SEQUENCE:1\n"+END,"late EXT-X-MEDIA-SEQUENCE");
  for(String tag:new String[]{
    "KEY:METHOD=SAMPLE-AES,URI=\"key\"",
    "KEY:METHOD=AES-128,URI=\"key.bin\",KEYFORMAT=\"com.apple.streamingkeydelivery\"",
    "KEY:METHOD=AES-128,URI=\"key.bin\",KEYFORMATVERSIONS=\"2\"",
    "KEY:METHOD=AES-128,URI=\"key.bin\",KEYFORMAT=\"identity\",KEYFORMATVERSIONS=\"2\"",
    "KEY:METHOD=AES-128",
    "KEY:METHOD=AES-128,URI=\"http://media.example.org/key.bin\"",
    "KEY:METHOD=AES-128,URI=\"key.bin\",IV=0x0011",
    "KEY:METHOD=AES-128,URI=\"key.bin\",IV=0x00112233445566778899aabbccddeeff00",
    "KEY:METHOD=AES-128,URI=\"key.bin\",IV=00112233445566778899aabbccddeeff",
    "KEY:METHOD=AES-128,URI=\"key.bin\",IV=0x00112233445566778899aabbccddeezz",
    "KEY:METHOD=AES-128,URI=\"key.bin\",IV=\"0x00112233445566778899aabbccddeeff\"",
    "KEY:METHOD=NONE,URI=\"\"",
    "KEY:METHOD=NONE,",
    "KEY:METHOD=AES-128,METHOD=NONE","KEY:METHOD=NONE,METHOD=AES-128","KEY:METHOD=NONE,METHOD=NONE",
    "KEY:URI=\"key\"",
    "KEY:METHOD=NONE,URI=\"unclosed","KEY:METHOD=\"NONE\"",
    "BYTERANGE:1024@0","DISCONTINUITY","GAP","PART:DURATION=0.2,URI=\"p\"","I-FRAMES-ONLY"})
   reject(HEADER+"#EXT-X-"+tag+"\n"+SEG+END,tag);
  Playlist noneOnly=Playlist.parse(BASE,HEADER+"#EXT-X-KEY:METHOD=NONE\n#EXT-X-SESSION-KEY:METHOD=NONE\n"+SEG+END);
  check(noneOnly.segments.size()==1&&!noneOnly.hasKeys&&noneOnly.segmentKeys.get(0)==null,
   "unencrypted METHOD=NONE accepted");
  try{
   Playlist.parse(BASE,HEADER+"#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"https://example.org/k\"\n"+SEG+END);
   throw new AssertionError("Should reject SAMPLE-AES with detail");
  }catch(Playlist.Problem expected){
   check("Encrypted streams are unsupported (SAMPLE-AES)".equals(expected.getMessage()),"SAMPLE-AES error message detail");
  }
  for(String value:new String[]{"0","-1","NaN","Infinity","oops"})
   reject(HEADER+"#EXTINF:"+value+",\nclip.ts\n"+END,"duration "+value);
  for(String url:new String[]{"http://cdn.example.org/a.ts","file:///a.ts","https://user:pass@cdn.example.org/a.ts",
    "https://cdn.example.org:99999/seg.ts","javascript:alert(1)"})
   reject(HEADER+"#EXTINF:2,\n"+url+"\n"+END,"unsafe segment");
  StringBuilder oversized=new StringBuilder(HEADER);
  for(int i=0;i<10001;i++)oversized.append(SEG);
  reject(oversized.append(END).toString(),"segment count cap");
  System.out.println("PASS: "+checks+" synthetic HLS playlist checks");
 }
}
