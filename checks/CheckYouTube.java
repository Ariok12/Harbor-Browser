package dev.harbor;
public class CheckYouTube {
 static int count;
 static void check(boolean ok){if(!ok)throw new AssertionError("Case "+count);count++;}
 public static void main(String[] args){
  if(args.length>0&&args[0].equals("script")){System.out.print(YouTubeSources.SCAN);return;}
  String id="TEST-a_Bc12";
  String canonical="https://www.youtube.com/watch?v="+id;
  for(String link:new String[]{canonical,"  youtu.be/"+id+"?si=private  ","https://www.youtu.be/"+id+"/#t=20",
    "HTTPS://M.YOUTUBE.COM:443/watch?list=abc&v="+id+"&t=32","music.youtube.com/watch?v="+id,
    "youtube.com/shorts/"+id+"/?feature=share","www.youtube-nocookie.com/embed/"+id,
    "https://www.youtube.com/live/"+id,"https://youtube.com/embed/"+id+"?start=10"})
   check(canonical.equals(YouTubeSources.canonicalPage(link)));
  for(String link:new String[]{null,"",id,"http://youtu.be/"+id,"ftp://youtube.com/watch?v="+id,
    "youtube.com.example.org/watch?v="+id,"untrusted.youtube.com/watch?v="+id,"youtu.be.evil/"+id,
    "https://user@youtube.com/watch?v="+id,"youtube.com@evil.test/watch?v="+id,
    "https://youtube.com:8443/watch?v="+id,"https://youtube.com:/watch?v="+id,
    canonical+"&%76="+id,"youtube.com/watch?v="+id+"%0A","youtu.be/"+id+"?v=ABCDEFGHIJK",
    canonical+" "+canonical,"youtube.com/playlist?list="+id,"youtube.com/shorts/short",
    "youtu.be/"+id+"/extra","youtube-nocookie.com/watch?v="+id,"youtube.com/redirect?q="+canonical,
    "https://youtu.be/"+id+"?si="+"x".repeat(8192)})
   check(YouTubeSources.canonicalPage(link).isEmpty());
  for(String prefix:new String[]{"https://youtube.com/watch?v=","https://m.youtube.com/shorts/","https://www.youtube-nocookie.com/embed/"})
   check(id.equals(YouTubeSources.videoId(prefix+id)));
  for(String prefix:new String[]{"http://youtube.com/watch?v=","https://notyoutube.com/watch?v=","https://youtube.com.example/watch?v=","https://youtube.com/watch?v=x&v="})
   check(YouTubeSources.videoId(prefix+id).isEmpty());
  String base="https://mock.googlevideo.com/videoplayback?itag=";
  check(YouTubeSources.sameTrack(base+"18&id=A",base+"18&id=A&alt=1",false));
  check(!YouTubeSources.sameTrack(base+"18&id=A",base+"18&id=B",false));
  check(!YouTubeSources.sameTrack(base+"18&id=A",base+"18&id=A&range=20-30",false));
  check(!YouTubeSources.sameTrack(base+"18&id=A",base+"22&id=A",false));
  check(!YouTubeSources.sameTrack(base+"18",base+"18",false));
  check(YouTubeSources.height(base+"18&mime=video%2Fmp4")==360);
  check(YouTubeSources.height(base+"22")==720);
  for(String suffix:new String[]{"137","140","22&sq=1","18&range=2-10","18&mime=audio%2Fmp4","18&itag=22","18&expire=1","18&s=cipher","18&drm=1","18&begin=2","18&%72ange=0-3"})
   check(YouTubeSources.height(base+suffix)==0);
  check(YouTubeSources.adaptive(base+"137",false));
  check(YouTubeSources.adaptive(base+"140&mime=audio%2Fmp4",true));
  check(!YouTubeSources.adaptive(base+"137&sq=0",false));
  check(!YouTubeSources.adaptive(base+"140",false));
  check(!YouTubeSources.adaptive(base+"18",false));
  check(!YouTubeSources.adaptive(base+"137&range=100-200",false));
  check(!YouTubeSources.adaptive(base.replace("mock.","bad")+"137",false));
  check(YouTubeSources.playlist("https://manifest.googlevideo.com/api/manifest/hls_playlist/abc"));
  check(!YouTubeSources.playlist("https://example.org/master.m3u8"));
  // Strict provider quality label validation & dimension formatter (no resolution inference).
  check("1080p".equals(YouTubeSources.cleanLabel("1080p")));
  check("1080p60".equals(YouTubeSources.cleanLabel("1080p60")));
  check("2160p60 HDR".equals(YouTubeSources.cleanLabel("2160p60 HDR")));
  check("1080p HDR10".equals(YouTubeSources.cleanLabel("1080p HDR10")));
  for(String bad:new String[]{null,"","medium","DASH video","Default","hd720","4K","1080","0","1","18","1080p, throttled","1080p\n","100p","9999p","1080p0","1080p999","audio only","1080p Premium"})
   check(YouTubeSources.cleanLabel(bad).isEmpty());
  check("1080p \u00B7 1920 \u00D7 816".equals(YouTubeSources.formatQuality("1080p",1920,816,"MP4 + audio")[0]));
  check("1080p \u00B7 1920 \u00D7 816 \u00B7 MP4 + audio".equals(YouTubeSources.formatQuality("1080p",1920,816,"MP4 + audio")[2]));
  check("1920 \u00D7 816".equals(YouTubeSources.formatQuality("",1920,816,"MP4 + audio")[0]));
  check("1920 \u00D7 816".equals(YouTubeSources.formatQuality("DASH video",1920,816,"MP4 + audio")[0]));
  check("816p".equals(YouTubeSources.formatQuality("",0,816,"MP4 + audio")[0]));
  check("1920 \u00D7 1080".equals(YouTubeSources.formatQuality("",1920,1080,"MP4 + audio")[0]));
  check("1080p \u00B7 1920 \u00D7 1080".equals(YouTubeSources.formatQuality("1080p",1920,1080,"MP4 + audio")[0]));
  check("1080p \u00B7 1080 \u00D7 1920".equals(YouTubeSources.formatQuality("1080p",1080,1920,"MP4 + audio")[0]));
  check("1080 \u00D7 1920".equals(YouTubeSources.formatQuality("",1080,1920,"MP4 + audio")[0]));
  check("1080p".equals(YouTubeSources.formatQuality("1080p",0,1080,"MP4 + audio")[0]));
  check("1080p \u00B7 816 px".equals(YouTubeSources.formatQuality("1080p",0,816,"MP4 + audio")[0]));
  check("1080p60 \u00B7 1920 \u00D7 1080".equals(YouTubeSources.formatQuality("1080p60",1920,1080,"MP4 + audio")[0]));
  check("1080p60".equals(YouTubeSources.formatQuality("1080p60",0,1080,"MP4 + audio")[0]));
  System.out.println("PASS: "+count+" YouTube URL and quality checks");
 }
}
