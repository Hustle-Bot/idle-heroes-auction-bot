package io.github.hustlebot.ihauctionbot.core

import java.time.ZoneId

/**
 * Fixed time zone for the tests (the test pictures and runs were recorded with German local time).
 * The app itself uses the device's time zone (StopCondition.zone).
 */
val BERLIN: ZoneId = ZoneId.of("Europe/Berlin")
