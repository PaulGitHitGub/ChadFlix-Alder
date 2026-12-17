package dev.alder

/** A room for the scene tests, by name: only the fields slice 4 draws from, so older lobby fields can go without touching it. */
internal fun roomFixture(title: String, facts: List<String>, seats: List<Seat>, logo: String?, late: RoomLate?, finished: RoomFinished?,
                         change: RoomLobby.Change?, matching: Boolean = false, noMatch: Boolean = false) =
    RoomState(title, "PG-13", facts, "5163", seats, logo = logo, art = "https://art.test/back", matching = matching, noMatch = noMatch,
        late = late, finished = finished, change = change)
