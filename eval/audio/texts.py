"""What the synthetic audio says. Wake phrases, and speech that must not wake."""

# The default, the owner's current one, a suggestion from Settings and one arbitrary typed phrase.
PHRASES = ["Hey Pitcrew", "Ok Buddy", "Hey Copilot", "Hey Rocket"]

# How a phrase is written for the voice, so it is pronounced as meant.
SPOKEN = {"Hey Pitcrew": "Hey pit crew", "Ok Buddy": "Okay buddy", "Hey Copilot": "Hey co-pilot", "Hey Rocket": "Hey rocket"}

# Sentences that sound like a phrase without being it. Reported separately, as a rate per sentence, not per hour.
DECOYS = """Okay, but I told you already.
Okay, but where is the bridge?
Okay, bye, see you tomorrow.
Okay, bro, let it be.
Okay, body temperature is normal.
Okay, everybody, listen to me.
Hey, but that's not fair.
Okay, birdie, fly away.
It was a muddy road, okay?
Okay, baby, go to sleep.
Hey, pit stop after this.
Hey, picture this.
Hey, Peter grew up in Pune.
They pitched a new crew yesterday.
Hey, crew, we are leaving.
The pit was deep, and the crew waited.
Hey, pick up your shoes.
Hey, copy that.
Hey, the pilot is here.
He is a co-owner of the plot.
Hey, couple of minutes only.
Hey, racket is in the back seat.
Hey, pocket the change.
Hey, rock it like last time.
Hey, the market is closed.
Hey, rocky road ahead.
Okay, we will buy it later.
A bit of crewing is fine.
Okay, but the body of the car is damaged.
Hey, what did the doctor say?""".split("\n")

# Ordinary talk in a car, with Indian-English turns of phrase.
TALK = """Did you eat anything since morning?
I will reach home by eight only.
The traffic on this road is too much.
Turn left after the next signal.
We should fill petrol before the highway.
My cousin is getting married next month.
Kindly do the needful and send the report.
Yesterday the power went off for two hours.
What is the rate of tomatoes these days?
Take some rest, you look tired.
He has gone out of station for a week.
The meeting got preponed to ten o'clock.
I think it is going to rain in the evening.
Put the windows up, there is so much dust.
Our flight is on Saturday morning.
She is doing her masters in Bangalore.
There is a good dosa place near the temple.
Don't worry, we have plenty of time.
The signal is not working at the junction.
I forgot my wallet at the office.
The match was very exciting last night.
Children have exams from Monday.
Can you believe the price of onions?
Let us stop for tea somewhere.
The road work has been going on for a year.
His phone is always switched off.
We can talk about this after lunch.
Why is that truck driving so slowly?
The weather is pleasant today, no?
I have to submit the form by Friday.
Amma said she will call in the evening.
It takes forty minutes if there is no jam.
The new flyover has made things easier.
You should have told me earlier.
I am thinking of changing my job.""".split("\n")

# Said after a phrase in the same breath.
SAME_BREATH = ["pause the music", "next song", "what time is it", "read my messages"]
