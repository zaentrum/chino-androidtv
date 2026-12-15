package cloud.nalet.chino.tv.data

/**
 * The five rows of home (section 4.6.2 of the specification) a person can
 * switch off in settings (change 16.C28). [id] is what the account keeps in
 * `home_rows_hidden` on the server; [label] is the row's name, which is the
 * switch's too.
 */
enum class HomeRow(val id: String, val label: String) {
    ContinueWatching("continue-watching", "continue watching"),
    NextUp("next-up", "next up"),
    RecentlyAddedMovies("recently-added-movies", "recently added movies"),
    RecentlyAddedShows("recently-added-shows", "recently added shows"),
    TopRated("top-rated", "top rated"),
}
