#!/bin/bash
# Three endless live HLS channels, and logos.
R=$1; mkdir -p $R/hls/{1,2,3} $R/logo
F=/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf
i=0
for c in 1:0x1a3a6b:smptebars 2:0x1c5a2c:testsrc2 3:0x5a2a1c:testsrc; do
  IFS=: read n col src <<< "$c"
  nohup ffmpeg -loglevel error -re -f lavfi -i "$src=size=640x360:rate=25" -f lavfi -i "sine=frequency=$((n*220)):sample_rate=44100" \
    -vf "drawtext=fontfile=$F:text='LIVE $n  %{localtime\:%T}':fontsize=44:fontcolor=white:box=1:boxcolor=black@0.7:x=(w-tw)/2:y=(h-th)/2" \
    -c:v libx264 -preset ultrafast -tune zerolatency -profile:v baseline -g 50 -pix_fmt yuv420p -c:a aac -b:a 64k \
    -f hls -hls_time 2 -hls_list_size 6 -hls_flags delete_segments -hls_segment_filename "$R/hls/$n/seg%05d.ts" $R/hls/$n/index.m3u8 > $R/ff$n.log 2>&1 &
done
python3 - "$R" <<'P'
import sys; from PIL import Image, ImageDraw, ImageFont
f=ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",44)
for pre,n in (("in",131),("us",75)):
    for i in range(1,n):
        im=Image.new("RGBA",(300,160),(0,0,0,0)); d=ImageDraw.Draw(im); d.text((150,80),f"{pre.upper()} {i}",font=f,fill="white",anchor="mm"); im.save(f"{sys.argv[1]}/logo/{pre}{i}.png")
P
