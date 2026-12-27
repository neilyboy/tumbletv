#!/bin/sh
set -eu
# Fixed packet rate lets the fixture introduce a gap without downloading media.
exec ffmpeg -v error -nostdin -n -f lavfi -i testsrc2=size=640x360:rate=30 \
  -f lavfi -i anullsrc=r=48000:cl=stereo -t 45 -c:v libx264 -preset veryfast \
  -pix_fmt yuv420p -g 30 -b:v 900k -maxrate 1100k -bufsize 900k \
  -c:a aac -b:a 64k -muxrate 1504000 -f mpegts "${1:?choose an unused .ts output path}"
