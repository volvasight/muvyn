package com.volvasight.muvyn.data.source

/**
 * The song exists but has no audio to play (removed, blocked, age-restricted, no audio stream). On the JVM a
 * FileNotFoundException, so the player doesn't retry it (about 8 s of retries before) and moves on to the next song at once.
 */
expect class NoAudioException(message: String) : Exception
