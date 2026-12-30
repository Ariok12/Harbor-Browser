// Pipe the compiled scanner from java dev.harbor.CheckYouTube script into this test.
const vm=require('node:vm'),assert=require('node:assert/strict');
const source=require('node:fs').readFileSync(0,'utf8');
const id='TEST-a_Bc12',base='https://mock.googlevideo.com/videoplayback?itag=';
const response={videoDetails:{videoId:id,lengthSeconds:'72',title:'Test video'},
 streamingData:{formats:[
 {url:base+'18',width:640,height:272,qualityLabel:'360p',mimeType:'video/mp4',approxDurationMs:72000},
 {url:base+'22',mimeType:'video/mp4',approxDurationMs:30000},
 {signatureCipher:'unsupported',mimeType:'video/mp4'}],
 adaptiveFormats:[
 {url:base+'137',width:1920,height:816,qualityLabel:'1080p',mimeType:'video/mp4; codecs="avc1.640028"'},
 {url:base+'136',width:1280,height:720,mimeType:'video/mp4; codecs="avc1.64001f"',drmTrackType:'PROTECTED'},
 {url:base+'299',width:1920,height:1080,qualityLabel:'1080p60',mimeType:'video/mp4; codecs="avc1.64002a"'},
 {url:base+'135',width:1080,height:1920,mimeType:'video/mp4; codecs="avc1.4d4028"'},
 {url:base+'134',height:816,mimeType:'video/mp4; codecs="avc1.4d401f"'},
 {url:base+'140',mimeType:'audio/mp4; codecs="mp4a.40.2"'}],
 hlsManifestUrl:'https://manifest.googlevideo.com/playlist.m3u8'}};
const video={duration:72,currentSrc:base+'18'},player={querySelector:()=>video,classList:{contains:()=>false},getPlayerResponse:()=>response,getVideoData:()=>({video_id:id})};
const env={URL,location:{href:'https://m.youtube.com/watch?v='+id},window:{},document:{querySelector:s=>s==='#movie_player'?player:null}};
const scan=()=>JSON.parse(JSON.stringify(vm.runInNewContext(source,env,{timeout:1000})));
let result=scan();
assert.equal(result.ms,72000);
assert.deepEqual(result.choices,[base+'18',base+'18']);
assert.deepEqual(result.choiceInfo,[[640,272,'360p'],[640,272,'360p']]);
assert.deepEqual(result.audio,[base+'140']);
assert.deepEqual(result.video,[[base+'137',816],[base+'299',1080],[base+'135',1920],[base+'134',816]]);
assert.deepEqual(result.videoInfo,[[1920,816,'1080p'],[1920,1080,'1080p60'],[1080,1920,''],[0,816,'']]);
assert.equal(result.playlist,response.streamingData.hlsManifestUrl);
env.location.href='https://www.youtube.com/shorts/NEW12345678';
assert.deepEqual(scan().choices,[]);
assert.equal(scan().audio,undefined);
env.location.href='https://www.youtube.com/embed/'+id;
video.mediaKeys={};assert.equal(scan().reason,'protected');delete video.mediaKeys;
video.duration=Infinity;assert.equal(scan().reason,'live');video.duration=72;
response.streamingData.adaptiveFormats.pop();assert.equal(scan().video,undefined);
player.classList.contains=()=>true;assert.equal(scan().reason,'ad');
console.log('PASS: current player, quality, matching tracks, preview rejection, stale SPA response, live, protected and ad cases');
