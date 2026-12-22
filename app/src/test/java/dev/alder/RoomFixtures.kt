package dev.alder

/** A room for the scene tests, by name: only the fields slice 4 draws from, so older lobby fields can go without touching it. */
/** [s] as the room has it once this late TV is let into the film: no late part, the film under way with this TV in it (the
 *  lobby hands off to the player). */
internal fun intoFilm(s: RoomState) = s.copy(late = null, ref = RoomLobby(1, 2, 1, 2,
    listOf(RoomViewer(1, "Maya", "watching", true, true, true, false), RoomViewer(2, "Alex", "catching", true, true, false, true)),
    "running", 0, false, null, null))

/** [p] with The Story So Far up in the film. */
internal fun withRecap(p: RoomPlay, recap: RoomRecap?) = p.copy(recap = recap)

internal fun roomFixture(title: String, facts: List<String>, seats: List<Seat>, logo: String?, late: RoomLate?, finished: RoomFinished?,
                         change: RoomLobby.Change?, matching: Boolean = false, noMatch: Boolean = false) =
    RoomState(title, "PG-13", facts, "5163", seats, logo = logo, art = "https://art.test/back", matching = matching, noMatch = noMatch,
        late = late, finished = finished, change = change)
