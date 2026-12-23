const VERSION = "0.1.0";
const LEVELS = ["Easy", "Medium", "Hard", "Expert", "Master"];
const SHELVES = {
  books: {
    name: "Books",
    part: "Chapter",
    items: [
      { id: "b1", title: "The Sorcerer's Stone", file: "questions/b1.json", parts: [
        "The Boy Who Lived",
        "The Vanishing Glass",
        "The Letters from No One",
        "The Keeper of the Keys",
        "Diagon Alley",
        "The Journey from Platform Nine and Three-Quarters",
        "The Sorting Hat",
        "The Potions Master",
        "The Midnight Duel",
        "Halloween",
        "Quidditch",
        "The Mirror of Erised",
        "Nicolas Flamel",
        "Norbert the Norwegian Ridgeback",
        "The Forbidden Forest",
        "Through the Trapdoor",
        "The Man with Two Faces"
      ] },
      { id: "b2", title: "The Chamber of Secrets" },
      { id: "b3", title: "The Prisoner of Azkaban" },
      { id: "b4", title: "The Goblet of Fire" },
      { id: "b5", title: "The Order of the Phoenix" },
      { id: "b6", title: "The Half-Blood Prince" },
      { id: "b7", title: "The Deathly Hallows" }
    ]
  },
  movies: {
    name: "Movies",
    part: "Part",
    items: [
      { id: "m1", title: "The Sorcerer's Stone" },
      { id: "m2", title: "The Chamber of Secrets" },
      { id: "m3", title: "The Prisoner of Azkaban" },
      { id: "m4", title: "The Goblet of Fire" },
      { id: "m5", title: "The Order of the Phoenix" },
      { id: "m6", title: "The Half-Blood Prince" },
      { id: "m7", title: "The Deathly Hallows, Part 1" },
      { id: "m8", title: "The Deathly Hallows, Part 2" }
    ]
  }
};
