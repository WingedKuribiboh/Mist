cmake_minimum_required(VERSION 3.22.1)
project(mistrcheevos C)

set(CMAKE_C_STANDARD 99)

# Matches this build: ROMs aren't zipped, and encrypted-platform support (3DS) needs its own key
# material Mist has no way to supply, so both are left out rather than carrying dead code.
add_compile_definitions(RC_HASH_NO_ZIP RC_HASH_NO_ENCRYPTED)

add_library(mistrcheevos SHARED
    native-hash.c
    rcheevos/src/hash/rc_hash.c
    rcheevos/src/hash/rc_hash_rom.c
    rcheevos/src/hash/rc_hash_disc.c
    rcheevos/src/hash/rc_cdreader.c
    rcheevos/src/util/md5.c
    rcheevos/src/util/rc_compat.c
    rcheevos/src/util/rc_util.c
    rcheevos/src/util/rc_version.c
)

target_include_directories(mistrcheevos PRIVATE
    rcheevos/include
    rcheevos/src
)

target_link_libraries(mistrcheevos log)
