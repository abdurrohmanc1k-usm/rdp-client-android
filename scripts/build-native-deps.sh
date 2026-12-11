#!/bin/bash
# Builds BoringSSL and FreeRDP for one Android ABI from the pinned submodules and installs them
# (static libraries, headers and CMake package files) into a prefix the app's CMake project reads.
#   scripts/build-native-deps.sh <abi> <prefix> [jobs]
# Needs ANDROID_NDK_HOME (Gradle passes it), cmake 3.22+ and ninja.
set -euo pipefail

ABI=$1
PREFIX=$2
JOBS=${3:-3}
MIN_SDK=${MIN_SDK:-26}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
CMAKE=${CMAKE:-cmake}
NDK=${ANDROID_NDK_HOME:?ANDROID_NDK_HOME is not set}
WORK=$PREFIX/../work-$ABI
STAMP=$PREFIX/.stamp

# Rebuild only when a pinned commit or this script changed.
STATE="$(git -C "$ROOT/external/boringssl" rev-parse HEAD) $(git -C "$ROOT/external/freerdp" rev-parse HEAD) $(sha1sum "$0" "$ROOT"/scripts/patches/*.patch | cut -d' ' -f1 | tr -d '\n') $MIN_SDK"
if [ -f "$STAMP" ] && [ "$(cat "$STAMP")" = "$STATE" ]; then
  exit 0
fi
rm -rf "$PREFIX" "$WORK"
mkdir -p "$PREFIX/lib" "$PREFIX/include" "$WORK"

TOOLCHAIN=(
  -G Ninja
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake"
  -DANDROID_ABI="$ABI"
  -DANDROID_PLATFORM="android-$MIN_SDK"
  -DANDROID_STL=c++_static
  -DCMAKE_BUILD_TYPE=Release
  -DCMAKE_POSITION_INDEPENDENT_CODE=ON
  -DCMAKE_C_FLAGS="-ffunction-sections -fdata-sections"
  -DCMAKE_CXX_FLAGS="-ffunction-sections -fdata-sections"
)

# BoringSSL: libcrypto and libssl only. The pinned upstream tree is copied and patched, so the
# submodule stays untouched (scripts/patches: SSL_set_enforce_rsa_key_usage also in TLS 1.3).
BSSL_SRC="$WORK/boringssl-src"
mkdir -p "$BSSL_SRC"
git -C "$ROOT/external/boringssl" archive HEAD | tar -x -C "$BSSL_SRC"
for patch in "$ROOT"/scripts/patches/boringssl-*.patch; do
  patch -p1 -d "$BSSL_SRC" < "$patch"
done
"$CMAKE" -S "$BSSL_SRC" -B "$WORK/boringssl" "${TOOLCHAIN[@]}" \
  -DBUILD_SHARED_LIBS=OFF -DBUILD_TESTING=OFF
"$CMAKE" --build "$WORK/boringssl" --target crypto ssl -j "$JOBS"
cp "$WORK/boringssl/libcrypto.a" "$WORK/boringssl/libssl.a" "$PREFIX/lib/"
cp -r "$BSSL_SRC/include/openssl" "$PREFIX/include/"

# FreeRDP: client library and the channels the app uses, statically linked.
"$CMAKE" -S "$ROOT/external/freerdp" -B "$WORK/freerdp" "${TOOLCHAIN[@]}" \
  -DCMAKE_INSTALL_PREFIX="$PREFIX" \
  -DCMAKE_FIND_ROOT_PATH="$PREFIX" \
  -DOPENSSL_ROOT_DIR="$PREFIX" \
  -DOPENSSL_INCLUDE_DIR="$PREFIX/include" \
  -DOPENSSL_CRYPTO_LIBRARY="$PREFIX/lib/libcrypto.a" \
  -DOPENSSL_SSL_LIBRARY="$PREFIX/lib/libssl.a" \
  -DOPENSSL_USE_STATIC_LIBS=ON \
  -DBUILD_SHARED_LIBS=OFF \
  -DWITHOUT_FREERDP_3x_DEPRECATED=ON \
  -DWITH_CLIENT_COMMON=ON -DWITH_CLIENT=OFF -DWITH_CLIENT_CHANNELS=ON \
  -DWITH_SERVER=OFF -DWITH_SAMPLE=OFF -DWITH_WINPR_TOOLS=OFF -DWITH_MANPAGES=OFF \
  -DWITH_MEDIACODEC=ON -DWITH_FFMPEG=OFF -DWITH_SWSCALE=OFF -DWITH_OPENH264=OFF \
  -DWITH_OPENSLES=ON -DWITH_AAUDIO=ON \
  -DWITH_JSON_DISABLED=ON -DWITH_AAD=OFF -DWITH_URIPARSER=OFF \
  -DWITH_PCSC=OFF -DWITH_SMARTCARD_PCSC=OFF -DWITH_KRB5=OFF -DWITH_FUSE=OFF -DWITH_CUPS=OFF \
  -DCHANNEL_URBDRC=OFF -DCHANNEL_PRINTER=OFF -DCHANNEL_SMARTCARD=OFF -DCHANNEL_SERIAL=OFF \
  -DCHANNEL_PARALLEL=OFF -DCHANNEL_RDPECAM=OFF -DCHANNEL_TSMF=OFF -DCHANNEL_RDPEWA=OFF \
  -DWITH_INTERNAL_RC4=ON -DWITH_INTERNAL_MD4=ON -DWITH_INTERNAL_MD5=ON \
  -DWITH_UNICODE_BUILTIN=ON -DWITH_TIMEZONE_ICU=OFF -DWITH_VERBOSE_WINPR_ASSERT=OFF \
  -DWITH_CCACHE=OFF -DWITH_CLANG_FORMAT=OFF -DWITH_SIMD=ON \
  -DWITH_LAME=OFF -DWITH_FAAD2=OFF -DWITH_FAAC=OFF -DWITH_GSM=OFF -DWITH_SOXR=OFF -DWITH_OPUS=OFF \
  -DWITH_CAIRO=OFF -DWITH_PKCS11=OFF -DWINPR_UTILS_IMAGE_PNG=OFF -DWINPR_UTILS_IMAGE_WEBP=OFF \
  -DWINPR_UTILS_IMAGE_JPEG=OFF
"$CMAKE" --build "$WORK/freerdp" -j "$JOBS"
"$CMAKE" --install "$WORK/freerdp"

echo "$STATE" > "$STAMP"
rm -rf "$WORK"
