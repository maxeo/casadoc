package net.maxeo.casadoc.webedit

import net.maxeo.casadoc.R

/** Le frasi della pagina che taglia un audio, oltre a quelle di ogni editor. */
internal val AUDIO = listOf(
    "unfinished_title" to R.string.sound_unfinished_title, "unfinished_text" to R.string.sound_unfinished_text, "discard" to R.string.sound_restart,
    "photo_saved" to R.string.library_copy_saved_original_kept, "play" to R.string.common_play, "back_seconds" to R.string.websound_back, "on_seconds" to R.string.websound_on,
    "speed" to R.string.audio_speed, "repeat" to R.string.audio_repeat, "timer" to R.string.audio_timer, "timer_off" to R.string.websound_timer_off,
    "timer_minutes" to R.string.audio_timer_in, "timer_at_end" to R.string.audio_timer_at_end, "chapters" to R.string.audio_chapters, "in_folder" to R.string.audio_in_folder,
    "sound_wave" to R.string.sound_wave, "sound_overview" to R.string.sound_overview, "sound_reading" to R.string.sound_reading, "split" to R.string.studio_split,
    "span_from" to R.string.websound_span_from, "span_to" to R.string.websound_span_to, "keep_span" to R.string.sound_keep_span, "remove" to R.string.studio_remove,
    "let_go" to R.string.studio_leave, "whole" to R.string.studio_zoom_whole_short, "add_audio" to R.string.studio_add, "piece" to R.string.websound_piece,
    "piece_of" to R.string.sound_piece_of, "piece_source" to R.string.sound_piece_source, "pieces" to R.string.websound_pieces, "span" to R.string.studio_mark,
    "volume" to R.string.studio_volume, "db" to R.string.studio_db, "seconds" to R.string.studio_seconds, "fade_in" to R.string.video_fade_in, "fade_out" to R.string.video_fade_out,
    "clean" to R.string.studio_clean, "clean_detail" to R.string.studio_clean_detail, "voice" to R.string.studio_voice, "voice_detail" to R.string.studio_voice_detail,
    "move_before" to R.string.sound_move_before, "move_after" to R.string.sound_move_after, "hint_piece" to R.string.sound_hint_piece, "hint_sound" to R.string.websound_hint,
    "copied" to R.string.studio_copied, "paste" to R.string.studio_paste, "nothing_copied" to R.string.sound_nothing_copied, "nothing_chosen" to R.string.websound_nothing_chosen, "sound_here" to R.string.websound_here,
    "sound_cannot_play" to R.string.sound_cannot_play, "sound_draft" to R.string.websound_draft, "sound_missing" to R.string.studio_missing_export, "sound_save" to R.string.sound_save_detail,
    "wav_plain" to R.string.sound_wav_plain, "chapters_kept" to R.string.sound_chapters_kept, "chapters_elsewhere" to R.string.sound_chapters_elsewhere,
    "m4a_detail" to R.string.saveas_m4a_detail, "mp3_detail" to R.string.saveas_mp3_detail, "opus_detail" to R.string.saveas_opus_detail,
    "flac_detail" to R.string.saveas_flac_detail, "wav_detail" to R.string.saveas_wav_detail, "edit_second" to R.string.websound_second, "previous_chapter" to R.string.websound_previous_chapter,
    "next_chapter" to R.string.websound_next_chapter, "whole_audio" to R.string.sound_overview, "whole_detail" to R.string.sound_whole_detail, "mixed" to R.string.sound_mixed,
    "level" to R.string.sound_level, "level_detail" to R.string.sound_level_detail, "bass" to R.string.sound_bass, "mid" to R.string.sound_mid, "treble" to R.string.sound_treble,
    "duration" to R.string.studio_duration, "quiet" to R.string.sound_quiet, "quiet_add" to R.string.sound_quiet_add, "pauses" to R.string.sound_pauses, "pauses_hint" to R.string.sound_pauses_hint,
    "pauses_floor" to R.string.sound_pauses_floor, "pauses_least" to R.string.sound_pauses_least, "pauses_found" to R.string.sound_pauses_found, "pauses_none" to R.string.sound_pauses_none,
    "pauses_wait" to R.string.sound_pauses_wait, "pauses_done" to R.string.sound_pauses_done,
    "bed" to R.string.sound_bed, "bed_add" to R.string.sound_bed_add, "bed_detail" to R.string.sound_bed_detail, "bed_starts" to R.string.sound_bed_starts, "bed_skip" to R.string.sound_bed_skip,
    "bed_repeat" to R.string.sound_bed_repeat, "bed_remove" to R.string.sound_bed_remove, "bed_duck" to R.string.studio_music_duck, "bed_from_start" to R.string.studio_music_from_start, "bed_from_here" to R.string.studio_music_from_here,
)
