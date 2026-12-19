# Tour video: the narration script

This is what the voice says in the 90-second tour (`frontend/src/assets/tour/splitmint-tour.mp4`). Each line starts at the time shown. Read at an easy, friendly pace: about two and a half words a second. If a line runs a little long, the next one waits for it.

| Starts at | On screen | Say |
|---|---|---|
| 0:00.8 | Home page, then sign-in | Splitmint helps flatmates and friends split shared costs. Sign in, or just try the demo. No sign-up needed. |
| 0:08.7 | Overview | Your overview shows who owes you, and whom you owe. |
| 0:11.9 | Step 1: a new table | First, make a table. Give it a name, like Thailand trip, and add your friends by email. |
| 0:24.1 | Step 2: a bill | Next, add a bill. Flights to Bangkok, ₹27,000, and Kabir paid. |
| 0:32.9 | Step 3: split by shares | Then choose how to split it: evenly, by exact amounts, by percent, by shares, or item by item from the bill. Here, Meera had two shares of dinner, and the others had one each. |
| 0:47.4 | Balances | Splitmint works out the fewest payments to settle up. |
| 0:50.5 | Step 4: "Why?" | Not sure why you owe something? Press "Why?" to see every expense behind it. |
| 0:55.0 | Step 5: UPI | Settle up with UPI. The QR code already has the amount filled in. |
| 1:00.5 | Step 6: trip mode | On a trip, turn on trip mode. Add a bill in Thai baht, and Splitmint turns it into rupees at that day's exchange rate. The bill keeps the original amount too, and everyone settles in rupees. |
| 1:18.7 | Step 7: join link | To bring people in, share a join link, as a QR code or on WhatsApp. |
| 1:24.4 | End | That's Splitmint. Try it free, without signing up. |

## Recording your own voice

1. Open the video and turn its sound off. Read along one line at a time, starting each line at its time above. Any phone voice recorder works; a quiet room with the phone about 20 cm away is enough.
2. Save the recording as a WAV file that starts at 0:00 with the video, for example `my-voice.wav`.
3. Put your voice in place of the generated one (the picture is copied, not changed):

   ```bash
   cd frontend/src/assets/tour
   ffmpeg -i splitmint-tour.mp4 -i my-voice.wav -map 0:v -map 1:a -c:v copy -c:a aac -b:a 64k -ac 1 -shortest new.mp4 && mv new.mp4 splitmint-tour.mp4
   ffmpeg -i splitmint-tour.webm -i my-voice.wav -map 0:v -map 1:a -c:v copy -c:a libopus -b:a 48k -ac 1 -shortest new.webm && mv new.webm splitmint-tour.webm
   ```

4. If your timing differs from the table, change the times in `splitmint-tour.vtt` so the captions match what you say.

## The generated voice

The voice in the video now is made by [Kokoro](https://github.com/hexgrad/kokoro), an open-weight text-to-speech model whose weights are released under the Apache 2.0 licence, running offline through the `kokoro-onnx` package. The voice is `af_heart` (a neutral American English voice), at 1.05 times normal speed. `scripts/make-voiceover.py` makes it from `scripts/tour-narration.json`; the `say` text there spells some words the way they should sound ("U P I", "twenty-seven thousand rupees"), and the `show` text is what the captions show.
