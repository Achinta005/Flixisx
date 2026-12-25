mod mpv;

use mpv::{MpvPlayer, PlayerSnapshot};
use std::sync::Mutex;
use tauri::State;

struct AppState {
    mpv: Mutex<MpvPlayer>,
}

#[tauri::command]
fn mpv_available() -> bool {
    MpvPlayer::is_mpv_available()
}

#[tauri::command]
fn mpv_play(
    state: State<'_, AppState>,
    title: String,
    url: String,
    access_token: Option<String>,
    is_video: bool,
    volume: f32,
    youtube_video_id: Option<String>,
) -> Result<String, String> {
    let mut player = state.mpv.lock().map_err(|_| "Player lock failed".to_string())?;
    player
        .play(&title, &url, access_token.as_deref(), is_video, volume, youtube_video_id.as_deref())
        .map_err(|e| e.to_string())?;
    Ok("ok".to_string())
}

#[tauri::command]
fn mpv_toggle_pause(state: State<'_, AppState>) {
    if let Ok(mut player) = state.mpv.lock() {
        player.toggle_pause();
    }
}

#[tauri::command]
fn mpv_seek_absolute(state: State<'_, AppState>, seconds: f64) {
    if let Ok(mut player) = state.mpv.lock() {
        player.seek_absolute(seconds);
    }
}

#[tauri::command]
fn mpv_seek_relative(state: State<'_, AppState>, delta: f64) {
    if let Ok(mut player) = state.mpv.lock() {
        player.seek_relative(delta);
    }
}

#[tauri::command]
fn mpv_set_volume(state: State<'_, AppState>, volume: f32) {
    if let Ok(mut player) = state.mpv.lock() {
        player.set_volume(volume);
    }
}

#[tauri::command]
fn mpv_set_audio_track(state: State<'_, AppState>, track_id: i64) {
    if let Ok(player) = state.mpv.lock() {
        player.set_audio_track(track_id);
    }
}

#[tauri::command]
fn mpv_set_sub_track(state: State<'_, AppState>, track_id: Option<i64>) {
    if let Ok(player) = state.mpv.lock() {
        player.set_sub_track(track_id);
    }
}

#[tauri::command]
fn mpv_stop(state: State<'_, AppState>) {
    if let Ok(mut player) = state.mpv.lock() {
        player.stop();
    }
}

#[tauri::command]
fn mpv_status(state: State<'_, AppState>) -> PlayerSnapshot {
    if let Ok(mut player) = state.mpv.lock() {
        player.poll();
        player.snapshot()
    } else {
        PlayerSnapshot::default()
    }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .manage(AppState {
            mpv: Mutex::new(MpvPlayer::new()),
        })
        .invoke_handler(tauri::generate_handler![
            mpv_available,
            mpv_play,
            mpv_toggle_pause,
            mpv_seek_absolute,
            mpv_seek_relative,
            mpv_set_volume,
            mpv_set_audio_track,
            mpv_set_sub_track,
            mpv_stop,
            mpv_status,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Flixisx desktop app");
}
