package com.earlink.lab;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothStatusCodes;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.graphics.Color;
import android.media.*;
import android.os.*;
import android.provider.Settings;
import android.widget.*;
import java.util.*;
import java.io.IOException;
import java.util.concurrent.CancellationException;

public class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Integer,CheckBox> boxes = new LinkedHashMap<>();
    private final Map<Integer,AudioDeviceInfo> outputs = new LinkedHashMap<>();
    private final List<Trial> trials = new ArrayList<>();
    private final StringBuilder history = new StringBuilder();
    private AudioManager audio;
    private LinearLayout root, deviceList;
    private TextView capabilities, report, status;
    private Button start, stop, refresh, confirm, deny, playLocal, pauseLocal, stopLocal;
    private LocalPlaybackSession playbackSession;
    private Uri selectedAudioUri;
    private boolean pickingLocalAudio;
    private TextView selectedAudio;
    private boolean running, eligible;
    private RouteVerification routeVerification;
    private final PlaybackEligibility playbackEligibility = new PlaybackEligibility();
    private TrialDiagnostics diagnostics;
    private long begun;
    private String lastRoutes = "";
    private static final int RATE=48000, SECONDS=15, PICK_AUDIO_REQUEST=41;
    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) { handleAudioDeviceChange(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) { handleAudioDeviceChange(); }
    };
    private static class Trial {
        final AudioDeviceInfo target; final AudioTrack track; final boolean accepted;
        Trial(AudioDeviceInfo d, AudioTrack t, boolean a) { target=d;track=t;accepted=a; }
    }
    private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private TextView label(String s, int size){TextView v=new TextView(this); v.setText(s);v.setTextSize(size);v.setTextColor(Color.rgb(225,233,245));v.setPadding(0,dp(7),0,dp(7));root.addView(v);return v;}
    private Button button(String s, Runnable r){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setOnClickListener(v->r.run());root.addView(b);return b;}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);audio=getSystemService(AudioManager.class);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(20),dp(26),dp(20),dp(32));root.setBackgroundColor(Color.rgb(17,24,39));scroll.addView(root);setContentView(scroll);
        audio.registerAudioDeviceCallback(deviceCallback,handler);
        label("EARLINK / LAB",13);label("Direct audio sharing",28);
        label("Pair your headphones in Android settings. Select two to four media outputs and run a quiet 15-second test. Keep system media volume low. No microphone or internet access.",15);
        capabilities=label("",14);
        button("Open Bluetooth settings",()->{stopTest("Stopped before settings");startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));});
        button("Allow Bluetooth access",()->{if(Build.VERSION.SDK_INT>=31&&!permitted())requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},7);else scan();});
        refresh=button("Refresh connected outputs",this::scan);
        label("Available media outputs",20);
        deviceList=new LinearLayout(this);deviceList.setOrientation(LinearLayout.VERTICAL);root.addView(deviceList);
        selectedAudio=label("No local audio selected",14);
        button("Choose local audio file",this::pickLocalAudio);
        playLocal=button("Play on verified outputs",this::startLocalPlayback);playLocal.setEnabled(false);
        pauseLocal=button("Pause local playback",this::toggleLocalPlaybackPause);pauseLocal.setEnabled(false);
        stopLocal=button("Stop local playback",this::stopLocalPlayback);stopLocal.setEnabled(false);
        start=button("Start simultaneous tone test",this::startTest);
        stop=button("Stop / restore normal playback",()->stopTest("Stopped by user"));stop.setEnabled(false);
        status=label("Ready",16);
        confirm=button("Both / all selected earphones audible",()->answer(true));confirm.setEnabled(false);
        deny=button("Not all earphones audible",()->answer(false));deny.setEnabled(false);
        label("Routing diagnostics",20);report=label("",13);report.setTextIsSelectable(true);
        label("Copy includes the trial summary and device capabilities, not individual output names or IDs.",13);
        button("Copy diagnostic report",()->{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("EarLink report",capabilities.getText()+"\n\n"+(diagnostics==null?"No trial started":diagnostics.render())));Toast.makeText(this,"Report copied",Toast.LENGTH_SHORT).show();});
        if(Build.VERSION.SDK_INT>=31&&!permitted())requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},7);
    }
    private void pickLocalAudio(){
        stopLocalPlayback();
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        pickingLocalAudio=true;
        try{
            startActivityForResult(intent,PICK_AUDIO_REQUEST);
        }catch(RuntimeException e){
            pickingLocalAudio=false;
            status.setText("Could not open the audio picker: "+e.getMessage());
        }
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode!=PICK_AUDIO_REQUEST)return;
        pickingLocalAudio=false;
        if(resultCode!=RESULT_OK||data==null||data.getData()==null)return;
        stopLocalPlayback();
        Uri uri=data.getData();
        String mime=getContentResolver().getType(uri);
        if(!LocalAudioFilePolicy.isSupportedAudioMimeType(mime)){
            selectedAudioUri=null;
            selectedAudio.setText("Unsupported or unknown audio format. Choose a file reported as audio/*.");
            status.setText("No supported local audio selected.");
            updateStartAvailability();
            return;
        }
        try{
            getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }catch(SecurityException|UnsupportedOperationException ignored){
            // Some document providers grant only a temporary read permission.
        }
        selectedAudioUri=uri;
        selectedAudio.setText("Selected local audio: "+displayName(uri)+" ("+mime+")");
        updateStartAvailability();
        status.setText(canStartLocalPlayback()
                ? "File ready. Start playback on the verified outputs."
                : "File selected. Complete a successful tone test and confirm that every selected headset is audible before playback.");
    }
    private String displayName(Uri uri){
        try(Cursor cursor=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cursor!=null&&cursor.moveToFirst()){
                int index=cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if(index>=0){String name=cursor.getString(index);if(name!=null&&!name.trim().isEmpty())return name;}
            }
        }catch(RuntimeException ignored){}
        return "Audio document";
    }
    private boolean permitted(){return Build.VERSION.SDK_INT<31||checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;}
    @Override protected void onResume(){super.onResume();if(!permitted())stopTest("Bluetooth permission unavailable; playback eligibility cleared");scan();}
    @Override public void onRequestPermissionsResult(int request,String[] p,int[] results){super.onRequestPermissionsResult(request,p,results);if(!permitted())stopTest("Bluetooth permission unavailable; playback eligibility cleared");scan();}
    private void updateReport(){report.setText((diagnostics==null?"No trial started":diagnostics.render())+"\n\n"+history);}
    private void log(String s){history.append(s).append('\n');updateReport();}
    private boolean mediaBluetooth(AudioDeviceInfo d){int t=d.getType();return t==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP||(Build.VERSION.SDK_INT>=31&&(t==AudioDeviceInfo.TYPE_BLE_HEADSET||t==AudioDeviceInfo.TYPE_BLE_SPEAKER));}
    private String desc(AudioDeviceInfo d){return DiagnosticFormatter.describeOutput(d!=null,d==null?-1:d.getType());}
    private String feature(int n){return n==BluetoothStatusCodes.FEATURE_SUPPORTED?"supported":n==BluetoothStatusCodes.FEATURE_NOT_SUPPORTED?"not supported":"unknown (code "+n+")";}
    private int selectedOutputCount(){int selected=0;for(CheckBox box:boxes.values())if(box.isChecked())selected++;return selected;}
    private boolean canStartLocalPlayback(){return playbackEligibility.canPlay(permitted(),selectedOutputCount());}
    private void handleAudioDeviceChange(){if(playbackSession!=null)stopLocalPlayback();if(routeVerification!=null||canStartLocalPlayback())stopTest("Audio outputs changed; repeat the tone test and listening confirmation");}
    private void updateStartAvailability(){
        int selected=selectedOutputCount();
        start.setEnabled(!running&&playbackSession==null&&RouteVerification.canStart(permitted(),selected));
        if(playLocal!=null)playLocal.setEnabled(playbackSession==null&&selectedAudioUri!=null&&playbackEligibility.canPlay(permitted(),selected));
        if(pauseLocal!=null){pauseLocal.setEnabled(playbackSession!=null);pauseLocal.setText(playbackSession!=null&&playbackSession.isPaused()?"Resume local playback":"Pause local playback");}
        if(stopLocal!=null)stopLocal.setEnabled(playbackSession!=null);
    }
    private void scan(){
        if(running)return;
        if(playbackSession!=null)stopLocalPlayback();
        if(routeVerification!=null||canStartLocalPlayback())stopTest("Route list refreshed; repeat the tone test and listening confirmation");
        Set<Integer> selected=new HashSet<>();for(Map.Entry<Integer,CheckBox> e:boxes.entrySet())if(e.getValue().isChecked())selected.add(e.getKey());
        outputs.clear();boxes.clear();deviceList.removeAllViews();
        StringBuilder c=new StringBuilder(Build.MANUFACTURER+" "+Build.MODEL+" • Android "+Build.VERSION.RELEASE+" (API "+Build.VERSION.SDK_INT+")\n");
        BluetoothManager manager=getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
        if(adapter==null)c.append("No Bluetooth adapter\n");
        else if(!permitted())c.append("Bluetooth permission not granted\n");
        else try{
            c.append("Bluetooth: ").append(adapter.isEnabled()?"on":"off").append('\n');
            if(Build.VERSION.SDK_INT>=33){c.append("LE Audio: ").append(feature(adapter.isLeAudioSupported())).append('\n');c.append("LE broadcast source: ").append(feature(adapter.isLeAudioBroadcastSourceSupported())).append('\n');}else c.append("LE broadcast check requires Android 13+\n");
            if (Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                try {
                    c.append("Paired devices (not necessarily connected): ").append(adapter.getBondedDevices().size()).append('\n');
                } catch (SecurityException e) {
                    c.append("Paired device access denied\n");
                }
            } else {
                c.append("Paired device access requires Bluetooth permission\n");
            }
        }catch(RuntimeException e){c.append("Bluetooth query failed: ").append(e.getClass().getSimpleName()).append('\n');}
        for(AudioDeviceInfo d:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))if(mediaBluetooth(d)){
            outputs.put(d.getId(),d);CheckBox b=new CheckBox(this);b.setText(desc(d));b.setTextColor(Color.WHITE);b.setChecked(selected.contains(d.getId()));b.setOnCheckedChangeListener((button,checked)->{if(!running&&(routeVerification!=null||canStartLocalPlayback()))stopTest("Selected outputs changed; repeat the tone test and listening confirmation");updateStartAvailability();});boxes.put(d.getId(),b);deviceList.addView(b);
        }
        c.append("Exposed Bluetooth media outputs: ").append(outputs.size());capabilities.setText(c.toString());
        if(outputs.size()<2){TextView v=new TextView(this);v.setText("Android exposes fewer than two media outputs. Pair/connect a second headset and refresh. This may indicate a platform limit.");v.setTextColor(Color.LTGRAY);deviceList.addView(v);}
        updateStartAvailability();
    }
    private short[] tone(){short[] a=new short[RATE*2];for(int i=0;i<a.length;i++){double t=i/(double)RATE;double p=t%1.0;double env=p<.04?p/.04:p<.45?1:p<.49?(.49-p)/.04:0;a[i]=(short)(32767*.08*env*Math.sin(2*Math.PI*440*t));}return a;}
    private void startTest(){
        if(running)return;
        List<AudioDeviceInfo> targets=new ArrayList<>();for(Map.Entry<Integer,CheckBox> e:boxes.entrySet())if(e.getValue().isChecked())targets.add(outputs.get(e.getKey()));
        if(!RouteVerification.canStart(permitted(),targets.size())){
            status.setText(!permitted()?"Bluetooth permission required; allow access before testing":targets.size()>RouteVerification.MAX_OUTPUTS?"Select no more than four outputs for the bounded playback pipeline.":"Select at least two different outputs.");
            updateStartAvailability();
            return;
        }
        history.setLength(0);diagnostics=new TrialDiagnostics(targets.size());begun=SystemClock.elapsedRealtime();updateReport();eligible=false;playbackEligibility.beginTrial();routeVerification=new RouteVerification(targets.size());confirm.setEnabled(false);deny.setEnabled(false);lastRoutes="";
        short[] pcm=tone();log("Requested outputs: "+targets.size());
        try{
            for(AudioDeviceInfo target:targets){
                AudioTrack t=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length*2).build();
                boolean registered=false;
                try{
                    if(t.getState()!=AudioTrack.STATE_INITIALIZED)throw new IllegalStateException("Track initialization failed");
                    boolean accepted=t.setPreferredDevice(target);trials.add(new Trial(target,t,accepted));registered=true;
                    if(t.write(pcm,0,pcm.length)!=pcm.length)throw new IllegalStateException("Short PCM write");
                    if(t.setLoopPoints(0,pcm.length,-1)!=AudioTrack.SUCCESS)throw new IllegalStateException("Loop setup failed");
                    t.setVolume(.25f);log(desc(target)+" preference accepted="+accepted);
                    if(!accepted){stopTest("Android rejected a requested audio route; no tone played. Refresh outputs and retry.");return;}
                }finally{if(!registered)t.release();}
            }
            for(Trial tr:trials)tr.track.play();
            running=true;begun=SystemClock.elapsedRealtime();start.setEnabled(false);stop.setEnabled(true);refresh.setEnabled(false);for(CheckBox b:boxes.values())b.setEnabled(false);handler.post(poll);
        }catch(RuntimeException e){log("Test error: "+e);stopTest("Test failed; tracks released");}
    }
    private final Runnable poll=new Runnable(){public void run(){
        if(!running)return;
        if(!permitted()){stopTest("Bluetooth permission lost; tracks released");return;}
        if(!selectedOutputsStillConnected()){stopTest("Selected output disconnected; tracks released");return;}
        long elapsed=SystemClock.elapsedRealtime()-begun;StringBuilder s=new StringBuilder();Set<Integer> actual=new HashSet<>();int matchedCount=0;
        try{int outputIndex=0;for(Trial tr:trials){AudioDeviceInfo routed=tr.track.getRoutedDevice();s.append(DiagnosticFormatter.describeTrack(++outputIndex,routed!=null,routed==null?-1:routed.getType())).append('\n');if(routed!=null)actual.add(routed.getId());if(RouteVerification.routeMatches(tr.accepted,tr.target.getId(),routed==null?null:routed.getId()))matchedCount++;}}
        catch(RuntimeException e){log("Route query failed: "+e);stopTest("Routing query failed");return;}
        String routes=s.toString();if(!routes.equals(lastRoutes)){log("At "+elapsed+" ms:\n"+routes);lastRoutes=routes;}
        boolean verified=matchedCount==trials.size()&&actual.size()==trials.size()&&trials.size()>=2;
        diagnostics.recordSample(matchedCount,elapsed);updateReport();
        // Let preferred outputs settle for two seconds, then require every later poll to match.
        if(elapsed>=RouteVerification.SETTLE_MILLIS)routeVerification.recordPoll(verified);
        eligible=routeVerification.canConfirm(elapsed>=SECONDS*1000,verified);
        confirm.setEnabled(eligible);deny.setEnabled(elapsed>=SECONDS*1000);
        status.setText((verified?"Distinct requested routes reported.":"Requested routes not all verified; simultaneous playback will stay disabled.")+"\n"+Math.max(0,SECONDS-elapsed/1000)+" seconds left");
        if(elapsed>=SECONDS*1000){diagnostics.finish(eligible,elapsed);log("Final route snapshot: "+(eligible?"distinct routes verified throughout the trial":"route verification failed or changed during the trial"));completeTest();}else handler.postDelayed(this,500);
    }};
    private boolean selectedOutputsStillConnected(){
        Set<Integer> connected=new HashSet<>();
        try{for(AudioDeviceInfo d:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))if(mediaBluetooth(d))connected.add(d.getId());}
        catch(RuntimeException e){return false;}
        for(Map.Entry<Integer,CheckBox> e:boxes.entrySet())if(e.getValue().isChecked()&&!connected.contains(e.getKey()))return false;
        return true;
    }
    private void startLocalPlayback(){
        if(playbackSession!=null)return;
        if(selectedAudioUri==null||!canStartLocalPlayback()){
            status.setText("Choose a local audio file and complete a successful two-output listening confirmation first.");
            updateStartAvailability();
            return;
        }
        List<AudioDeviceInfo> targets=new ArrayList<>();
        for(Map.Entry<Integer,CheckBox> e:boxes.entrySet())if(e.getValue().isChecked())targets.add(outputs.get(e.getKey()));
        if(!RouteVerification.canStart(permitted(),targets.size())){status.setText("Select two to four verified outputs.");return;}
        LocalPlaybackSession[] sessionRef=new LocalPlaybackSession[1];
        LocalPlaybackSession session=new LocalPlaybackSession(getContentResolver(),selectedAudioUri,targets,
                failure->handler.post(()->{
                    // Ignore completion from a session that was explicitly stopped or replaced.
                    if(playbackSession!=sessionRef[0])return;
                    playbackSession=null;
                    if(pauseLocal!=null){pauseLocal.setEnabled(false);pauseLocal.setText("Pause local playback");}
                    updateStartAvailability();
                    status.setText(failure==null?"Local playback finished.":failure instanceof CancellationException?"Local playback stopped.":"Playback stopped: "+failure.getMessage());
                }));
        sessionRef[0]=session;
        playbackSession=session;
        updateStartAvailability();
        status.setText("Starting local playback. Outputs will be checked again before audio is sent.");
        try{session.start();}
        catch(RuntimeException e){if(playbackSession==session)playbackSession=null;status.setText("Could not start playback: "+e.getMessage());updateStartAvailability();}
    }
    private void toggleLocalPlaybackPause(){
        LocalPlaybackSession active=playbackSession;
        if(active==null)return;
        try{
            if(active.isPaused()){
                active.resume();
                status.setText("Playback resumed after output routes were reverified.");
            }else{
                active.pause();
                status.setText("Playback paused on all selected outputs.");
            }
        }catch(IOException e){
            active.stop();
            status.setText("Could not safely resume playback: "+e.getMessage());
        }
        updateStartAvailability();
    }
    private void stopLocalPlayback(){
        LocalPlaybackSession active=playbackSession;
        if(active==null)return;
        playbackSession=null;
        active.stop();
        if(pauseLocal!=null){pauseLocal.setEnabled(false);pauseLocal.setText("Pause local playback");}
        updateStartAvailability();
        if(status!=null)status.setText("Local playback stopped; output tracks released.");
    }
    private void answer(boolean yes){if(!permitted()){stopTest("Bluetooth permission lost; confirmation cleared");return;}if(yes&&!eligible||!yes&&!deny.isEnabled())return;if(!selectedOutputsStillConnected()){stopTest("Selected output disconnected; refresh and repeat the test");scan();return;}diagnostics.recordListening(yes);playbackEligibility.confirmListening(yes);log("Manual listening result: "+(yes?"all selected audible after route verification (user reported)":"not all selected audible"));boolean ready=canStartLocalPlayback();stopTest("Listening result recorded",false);if(ready)status.setText(selectedAudioUri==null
                ? "Session verified. Choose a local audio file to enable playback."
                : "Session verified. Start playback on the selected outputs.");}
    private void completeTest(){handler.removeCallbacks(poll);running=false;playbackEligibility.completeTrial(eligible);for(Trial tr:trials){try{tr.track.stop();}catch(RuntimeException ignored){}try{tr.track.release();}catch(RuntimeException ignored){}}trials.clear();stop.setEnabled(false);refresh.setEnabled(true);updateStartAvailability();for(CheckBox b:boxes.values())b.setEnabled(true);status.setText(eligible?"Tone test passed route checks. Confirm only if all selected earphones were audible.":"Tone test complete, but route checks failed. You may record an unsuccessful listening result.");}
    private void stopTest(String reason){stopTest(reason,true);}
    private void stopTest(String reason,boolean invalidatePlaybackEligibility){handler.removeCallbacks(poll);running=false;eligible=false;if(invalidatePlaybackEligibility)playbackEligibility.invalidate();confirm.setEnabled(false);deny.setEnabled(false);for(Trial tr:trials){try{tr.track.stop();}catch(RuntimeException ignored){}try{tr.track.release();}catch(RuntimeException ignored){}}trials.clear();if(routeVerification!=null){routeVerification.invalidate();routeVerification=null;diagnostics.close(reason,Math.max(0,SystemClock.elapsedRealtime()-begun));log("Trial closed: "+reason);}if(stop!=null){stop.setEnabled(false);refresh.setEnabled(true);updateStartAvailability();for(CheckBox b:boxes.values())b.setEnabled(true);status.setText(reason);}}
    @Override protected void onPause(){stopLocalPlayback();if(!pickingLocalAudio&&(running||routeVerification!=null||canStartLocalPlayback()))stopTest("Stopped when app left foreground; route confirmation cleared");super.onPause();}
    @Override protected void onDestroy(){stopLocalPlayback();stopTest("Closed");audio.unregisterAudioDeviceCallback(deviceCallback);super.onDestroy();}
}
