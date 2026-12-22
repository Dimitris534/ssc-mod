# Copyright (c) 2016 The Chromium Embedded Framework Authors. All rights
# reserved. Use of this source code is governed by a BSD-style license that
# can be found in the LICENSE file.

# Download the CEF binary distribution for |platform| and |version| to
# |download_dir|. The |CEF_ROOT| variable will be set in global scope pointing
# to the extracted location.
# Visit https://cef-builds.spotifycdn.com/index.html for the list of
# supported platforms and versions.

function(DownloadCEF platform branch version download_dir)
  # Specify the binary distribution type and download directory.
  # SSC: the minimal distribution (release build, no debug symbols).
  set(CEF_DISTRIBUTION "cef_binary_${version}_${platform}_minimal")
  set(CEF_DOWNLOAD_DIR "${download_dir}")

  # The location where we expect the extracted binary distribution.
  set(CEF_ROOT "${CEF_DOWNLOAD_DIR}/${CEF_DISTRIBUTION}" CACHE INTERNAL "CEF_ROOT")

  # Download and/or extract the binary distribution if necessary.
  if(NOT IS_DIRECTORY "${CEF_ROOT}")
    # SSC: CEF's own build server, with its published SHA-1 checked. Newer builds
    # ship as .tar.xz, older ones as .tar.bz2: take whichever has a hash file.
    set(CEF_DOWNLOAD_FILENAME "")
    foreach(ext tar.xz tar.bz2)
      set(candidate "${CEF_DISTRIBUTION}.${ext}")
      string(REPLACE "+" "%2B" candidate_url "https://cef-builds.spotifycdn.com/${candidate}")
      file(DOWNLOAD "${candidate_url}.sha1" "${CEF_DOWNLOAD_DIR}/${candidate}.sha1" STATUS hash_status)
      list(GET hash_status 0 hash_code)
      if(hash_code EQUAL 0)
        file(READ "${CEF_DOWNLOAD_DIR}/${candidate}.sha1" CEF_SHA1)
        string(STRIP "${CEF_SHA1}" CEF_SHA1)
        string(LENGTH "${CEF_SHA1}" hash_length)
        if(hash_length EQUAL 40)
          set(CEF_DOWNLOAD_FILENAME "${candidate}")
          set(CEF_DOWNLOAD_URL_ESCAPED "${candidate_url}")
          break()
        endif()
      endif()
    endforeach()
    if(CEF_DOWNLOAD_FILENAME STREQUAL "")
      message(FATAL_ERROR "CEF ${version} for ${platform} is not on cef-builds.spotifycdn.com")
    endif()
    set(CEF_DOWNLOAD_PATH "${CEF_DOWNLOAD_DIR}/${CEF_DOWNLOAD_FILENAME}")

    if(NOT EXISTS "${CEF_DOWNLOAD_PATH}")
      message(STATUS "Downloading ${CEF_DOWNLOAD_URL_ESCAPED}...")
      file(
        DOWNLOAD "${CEF_DOWNLOAD_URL_ESCAPED}" "${CEF_DOWNLOAD_PATH}"
        EXPECTED_HASH SHA1=${CEF_SHA1}
        STATUS CEF_DOWNLOAD_STATUS
        )
      list(GET CEF_DOWNLOAD_STATUS 0 CEF_DOWNLOAD_CODE)
      if(NOT CEF_DOWNLOAD_CODE EQUAL 0)
        file(REMOVE "${CEF_DOWNLOAD_PATH}")
        message(FATAL_ERROR "Could not download CEF: ${CEF_DOWNLOAD_STATUS}")
      endif()
    endif()

    # Extract the binary distribution.
    message(STATUS "Extracting ${CEF_DOWNLOAD_PATH}...")
    execute_process(
      COMMAND ${CMAKE_COMMAND} -E tar xf "${CEF_DOWNLOAD_PATH}"
      WORKING_DIRECTORY ${CEF_DOWNLOAD_DIR}
      RESULT_VARIABLE CEF_EXTRACT_RESULT
      )
    if(NOT CEF_EXTRACT_RESULT EQUAL 0 OR NOT IS_DIRECTORY "${CEF_ROOT}")
      message(FATAL_ERROR "Could not extract ${CEF_DOWNLOAD_FILENAME}")
    endif()
  endif()
endfunction()
