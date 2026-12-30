# This player opens each GGUF at its byte offset in the signed APK. The
# underlying descriptor points to the whole APK. Let faults read only the
# active model instead of populating pages for all five model assets.
# Keep upstream pristine and make the one-line change in the build tree.
set(_ty_lsrc "${SRC_DIR}/llama/src/llama-model.cpp")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${_ty_lsrc}")
file(READ "${_ty_lsrc}" _ty_lcode)
set(_ty_arg "ml.init_mappings(true, use_mlock ?")
string(FIND "${_ty_lcode}" "${_ty_arg}" _ty_pos)
if(_ty_pos EQUAL -1)
  message(FATAL_ERROR "Review the new llama.cpp model mapping API before rebuilding.")
endif()
string(REPLACE "${_ty_arg}" "ml.init_mappings(false, use_mlock ?" _ty_lcode "${_ty_lcode}")
set(_ty_mapped "${CMAKE_CURRENT_BINARY_DIR}/ty-llama-model.cpp")
set(_ty_lcode "// Modified by TingYi for Android 1.3: map just the pages touched by this model.\n${_ty_lcode}")
file(CONFIGURE OUTPUT "${_ty_mapped}" CONTENT "${_ty_lcode}" @ONLY)
get_target_property(_ty_lfiles llama SOURCES)
list(FIND _ty_lfiles "llama-model.cpp" _ty_idx)
if(_ty_idx EQUAL -1)
  message(FATAL_ERROR "Unexpected llama.cpp sources.")
endif()
list(REMOVE_ITEM _ty_lfiles "llama-model.cpp")
list(APPEND _ty_lfiles "${_ty_mapped}")
set_property(TARGET llama PROPERTY SOURCES "${_ty_lfiles}")
