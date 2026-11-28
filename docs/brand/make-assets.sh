#!/bin/bash
# Regenerates the launcher icon layers and the store graphics from the mascot (capivara.png).
#   docs/brand/make-assets.sh        (needs ImageMagick 7 and the Inter font)
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../.." && pwd)
RES=$ROOT/app/src/main/res
STORE=$ROOT/docs/store
WORK=$(mktemp -d "${TMPDIR:-$ROOT/build}/brand.XXXXXX")
trap 'rm -r -- "$WORK"' EXIT

# The mascot without its empty margins, on a square canvas.
magick "$HERE/capivara.png" -trim +repage -gravity center -background none -extent 1233x1233 "$WORK/art.png"

# Adaptive icon: the mascot fills 58% of the 108 dp layer, inside the 66 dp safe circle.
# The monochrome layer keeps the outlines and dark areas, so the themed icon still reads.
for density in mdpi:108 hdpi:162 xhdpi:216 xxhdpi:324 xxxhdpi:432; do
  name=${density%%:*}
  canvas=${density##*:}
  size=$(( canvas * 58 / 100 ))
  mkdir -p "$RES/mipmap-$name"
  magick -size ${canvas}x${canvas} xc:none \( "$WORK/art.png" -resize ${size}x${size} \) -gravity center -composite -strip "$RES/mipmap-$name/ic_launcher_foreground.png"
  magick "$WORK/art.png" -resize ${size}x${size} \( +clone -alpha extract \) \
    \( -clone 0 -alpha off -colorspace gray -negate -level 35%,75% \) -delete 0 -compose Multiply -composite "$WORK/alpha.png"
  magick -size ${size}x${size} xc:black "$WORK/alpha.png" -alpha off -compose CopyOpacity -composite "$WORK/mono.png"
  magick -size ${canvas}x${canvas} xc:none "$WORK/mono.png" -gravity center -compose Over -composite -strip "$RES/mipmap-$name/ic_launcher_monochrome.png"
done

# The mascot inside the app (empty list, About).
magick "$WORK/art.png" -resize 480x480 -strip "$RES/drawable-nodpi/mascot.png"

# Play Store icon (512 x 512) and feature graphics (1024 x 500).
magick -size 512x512 radial-gradient:'#2E1A78-#201050' \( "$WORK/art.png" -resize 440x440 \) -gravity center -composite -depth 8 -strip "$STORE/icon-512.png"
banner() {
  magick -size 1024x500 gradient:"#201050-#3000A0" \
    \( -size 700x500 radial-gradient:"#2020C0-#2020C000" \) -gravity east -composite \
    \( "$WORK/art.png" -resize 440x440 \) -gravity east -geometry +16+0 -composite \
    -gravity west -font Inter-Bold -pointsize 92 -fill white -annotate +64-58 "CapivaRDP" \
    -font Inter-SemiBold -pointsize 38 -fill "#F0A030" -annotate +68+40 "$1" \
    -font Inter-Medium -pointsize 26 -fill "#E5DEFF" -annotate +68+100 "$2" -alpha off -depth 8 -strip "$3"
}
banner "Área de trabalho remota" "Seus computadores no Android" "$STORE/feature-graphic-pt.png"
banner "Remote desktop" "Your computers on Android" "$STORE/feature-graphic-en.png"
