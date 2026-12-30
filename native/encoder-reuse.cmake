# Private build of the pinned whisper source. Auto-detection already computes
# the first encoder pass over this exact mel and leaves cross-attention KV
# in the same state. Only reuse within a single call, never between windows.
# Keep upstream source and archives unchanged. Fail closed on source changes.
set(_ty_wsrc "${SRC_DIR}/whisper/src/whisper.cpp")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${_ty_wsrc}")
file(READ "${_ty_wsrc}" _ty_content)
function(ty_replace_once before after)
  string(FIND "${_ty_content}" "${before}" first)
  string(FIND "${_ty_content}" "${before}" last REVERSE)
  if(first LESS 0 OR NOT first EQUAL last)
    message(FATAL_ERROR "Unexpected whisper source. Recheck the auto-language encoder reuse patch.")
  endif()
  string(REPLACE "${before}" "${after}" _ty_content "${_ty_content}")
  set(_ty_content "${_ty_content}" PARENT_SCOPE)
endfunction()
# The small streaming VAD runs a graph for each 32 ms slice. Its upstream
# default of four workers per slice competes with both real ASR sessions.
ty_replace_once([=[struct whisper_vad_context_params vad_ctx_params = whisper_vad_default_context_params();]=]
[=[struct whisper_vad_context_params vad_ctx_params = whisper_vad_default_context_params();
        vad_ctx_params.n_threads = 1;]=])
ty_replace_once([=[// auto-detect language if not specified]=]
[=[bool ty_first_features = false;
    // auto-detect language if not specified]=])
ty_replace_once([=[params.language = whisper_lang_str(lang_id);]=]
[=[params.language = whisper_lang_str(lang_id);
        ty_first_features = params.audio_ctx == 0 && state->exp_n_audio_ctx == 0 &&
                            params.encoder_begin_callback == nullptr && params.offset_ms == 0;]=])
ty_replace_once([=[if (!whisper_encode_internal(*ctx, *state, seek, params.n_threads, params.abort_callback, params.abort_callback_user_data)) {]=]
[=[const bool ty_reuse = ty_first_features && seek == 0;
        ty_first_features = false;
        if (!ty_reuse && !whisper_encode_internal(*ctx, *state, seek, params.n_threads, params.abort_callback, params.abort_callback_user_data)) {]=])
set(_ty_local "${CMAKE_CURRENT_BINARY_DIR}/ty-whisper.cpp")
file(CONFIGURE OUTPUT "${_ty_local}" CONTENT "${_ty_content}" @ONLY)
get_target_property(_ty_files whisper SOURCES)
list(FIND _ty_files "whisper.cpp" _ty_idx)
if(_ty_idx LESS 0)
  message(FATAL_ERROR "Cannot locate whisper.cpp in 'whisper'")
endif()
list(REMOVE_ITEM _ty_files "whisper.cpp")
list(APPEND _ty_files "${_ty_local}")
set_property(TARGET whisper PROPERTY SOURCES "${_ty_files}")
