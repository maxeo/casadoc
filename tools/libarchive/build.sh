#!/bin/bash
# Rebuilds the AAR in libs/ from the versions in versions.txt. Needs the NDK written there, CMake 3.22 or newer, Ninja, patch and Python 3:
#   ANDROID_NDK=/path/android-ndk-r30 bash tools/libarchive/build.sh <work folder> [output.aar]
# The work folder keeps what is downloaded; every file is checked before it is used.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
work="${1:?work folder}"; mkdir -p "$work"; work="$(cd "$work" && pwd)"
out="${2:-$here/../../libs/libarchive-android-1.1.7-3.8.12.aar}"; mkdir -p "$(dirname "$out")"; out="$(cd "$(dirname "$out")" && pwd)/$(basename "$out")"
get() { sed -n "s/^$1 //p" "$here/versions.txt" | tr -d '\r'; }
# on Windows CMake wants C:/… and not /c/…
path() { if command -v cygpath > /dev/null; then cygpath -m "$1"; else echo "$1"; fi; }
fail() { echo "$*" >&2; exit 1; }

ndk="$(path "${ANDROID_NDK:?folder of the NDK}")"
grep -q "Pkg.Revision *= *$(get ndk)" "$ndk/source.properties" || fail "not NDK $(get ndk)"
bin="$(echo "$ndk"/toolchains/llvm/prebuilt/*/bin)"

fetch() { # name, file
  [ -f "$work/$2" ] || curl -sSfL -o "$work/$2" "$(get "$1_url")"
  echo "$(get "$1_sha256")  $work/$2" | sha256sum -c --quiet || fail "$2 is not the expected file"
}
fetch aar original.aar
fetch libarchive libarchive.tar.xz

la="$work/recipe"
plain=(-c core.autocrlf=false -c core.symlinks=false)
[ -d "$la" ] || git "${plain[@]}" clone -q --depth 1 -b "$(get recipe_tag)" "$(get recipe_url)" "$la"
[ "$(git -C "$la" rev-parse HEAD)" = "$(get recipe_commit)" ] || fail "the recipe is not the expected commit"
git -C "$la" checkout -q -f HEAD
ext="$la/library/src/main/jni/external"
for x in bzip2 lz4 mbedtls xz zstd; do
  git -C "$la" "${plain[@]}" submodule update -q --init --depth 1 "library/src/main/jni/external/$x"
  [ "$(git -C "$ext/$x" rev-parse HEAD)" = "$(get $x)" ] || fail "$x is not the expected commit"
done

# the new libarchive takes the place of the submodule; its tests are not needed, and have links that Windows cannot create
rm -rf "$ext/libarchive"; mkdir "$ext/libarchive"
tar -xJf "$work/libarchive.tar.xz" -C "$ext/libarchive" --strip-components 1 --exclude '*/test' --exclude '*/test_utils'

# what changed after 3.8.8: two more sources and a check. The included file is a link, which Windows does not follow
list="$la/library/CMakeLists.txt"
sed -i -e 's#archive_crc32\.h"#archive_crc32.c"#' -e 's#^\( *\)"${LIBARCHIVE_SOURCE_DIR}/archive_util\.c"#\1"${LIBARCHIVE_SOURCE_DIR}/archive_umask.c"\n&#' "$list"
[ "$(grep -cE 'archive_(crc32|umask)\.c"' "$list")" = 2 ] || fail "the list of sources has changed"
checks="$la/library/src/main/jni/LibarchiveChecks.cmake"
rm -f "$checks"; cp "$la/third_party/libarchive/LibarchiveChecks.cmake" "$checks"
printf '\nCHECK_FUNCTION_EXISTS(waitpid HAVE_WAITPID)\n' >> "$checks"

build() { # abi
  local b="$work/build/$1"; rm -rf "$b"
  # the paths of this computer must not end up in the library, nor change its build id
  local names="-ffile-prefix-map=$(path "$la")=. -ffile-prefix-map=$(path "$b")=."
  cmake -G Ninja -S "$(path "$la/library")" -B "$(path "$b")" -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DCMAKE_BUILD_TYPE=RelWithDebInfo \
    -DANDROID_ABI=$1 -DCMAKE_ANDROID_ARCH_ABI=$1 -DANDROID_PLATFORM=android-21 -DANDROID_STL=none \
    -DCMAKE_C_FLAGS="$names" -DCMAKE_ASM_FLAGS="$names" &&
  cmake --build "$(path "$b")" --target archive-jni -j "$jobs" &&
  "$bin/llvm-strip" --strip-unneeded -o "$(path "$b/stripped.so")" "$(path "$b/libarchive-jni.so")"
}
# all together: most of the time goes into CMake's checks, one after the other
jobs=$(( ($(nproc 2> /dev/null || echo 4) + 7) / 8 ))
libs=(); running=()
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
  build $abi > "$work/$abi.log" 2>&1 & running+=("$abi:$!")
  libs+=("$abi=$(path "$work/build/$abi/stripped.so")")
done
for x in "${running[@]}"; do wait "${x#*:}" || { tail -40 "$work/${x%%:*}.log"; fail "${x%%:*}: build failed, see $work/${x%%:*}.log"; }; done

"${PYTHON:-python3}" -I "$(path "$here/pack.py")" "$(path "$work/original.aar")" "$(path "$out")" "${libs[@]}"
sha256sum "$out"
[ "$(sha256sum < "$out" | cut -d" " -f1)" = "$(get result_sha256)" ] && echo "same as in versions.txt" || echo "not the file in versions.txt: with other versions, write there the new SHA-256"
