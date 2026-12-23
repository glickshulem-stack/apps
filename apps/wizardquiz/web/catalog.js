const VERSION = "0.4.1";
const LEVELS = ["Easy", "Medium", "Hard", "Expert", "Master"];
const SHELVES = {
  "books": {
    "name": "Books",
    "part": "Chapter",
    "items": [
      {
        "id": "b1",
        "title": "The Sorcerer's Stone",
        "file": "questions/b1.json",
        "parts": [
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
        ]
      },
      {
        "id": "b2",
        "title": "The Chamber of Secrets",
        "file": "questions/b2.json",
        "parts": [
          "The Worst Birthday",
          "Dobby's Warning",
          "The Burrow",
          "At Flourish and Blotts",
          "The Whomping Willow",
          "Gilderoy Lockhart",
          "Mudbloods and Murmurs",
          "The Deathday Party",
          "The Writing on the Wall",
          "The Rogue Bludger",
          "The Dueling Club",
          "The Polyjuice Potion",
          "The Very Secret Diary",
          "Cornelius Fudge",
          "Aragog",
          "The Chamber of Secrets",
          "The Heir of Slytherin",
          "Dobby's Reward"
        ]
      },
      {
        "id": "b3",
        "title": "The Prisoner of Azkaban",
        "file": "questions/b3.json",
        "parts": [
          "Owl Post",
          "Aunt Marge's Big Mistake",
          "The Knight Bus",
          "The Leaky Cauldron",
          "The Dementor",
          "Talons and Tea Leaves",
          "The Boggart in the Wardrobe",
          "Flight of the Fat Lady",
          "Grim Defeat",
          "The Marauder's Map",
          "The Firebolt",
          "The Patronus",
          "Gryffindor Versus Ravenclaw",
          "Snape's Grudge",
          "The Quidditch Final",
          "Professor Trelawney's Prediction",
          "Cat, Rat, and Dog",
          "Moony, Wormtail, Padfoot, and Prongs",
          "The Servant of Lord Voldemort",
          "The Dementor's Kiss",
          "Hermione's Secret",
          "Owl Post Again"
        ]
      },
      {
        "id": "b4",
        "title": "The Goblet of Fire",
        "file": "questions/b4.json",
        "parts": [
          "The Riddle House",
          "The Scar",
          "The Invitation",
          "Back to the Burrow",
          "Weasleys' Wizard Wheezes",
          "The Portkey",
          "Bagman and Crouch",
          "The Quidditch World Cup",
          "The Dark Mark",
          "Mayhem at the Ministry",
          "Aboard the Hogwarts Express",
          "The Triwizard Tournament",
          "Mad-Eye Moody",
          "The Unforgivable Curses",
          "Beauxbatons and Durmstrang",
          "The Goblet of Fire",
          "The Four Champions",
          "The Weighing of the Wands",
          "The Hungarian Horntail",
          "The First Task",
          "The House-Elf Liberation Front",
          "The Unexpected Task",
          "The Yule Ball",
          "Rita Skeeter's Scoop",
          "The Egg and the Eye",
          "The Second Task",
          "Padfoot Returns",
          "The Madness of Mr. Crouch",
          "The Dream",
          "The Pensieve",
          "The Third Task",
          "Flesh, Blood, and Bone",
          "The Death Eaters",
          "Priori Incantatem",
          "Veritaserum",
          "The Parting of the Ways",
          "The Beginning"
        ]
      },
      {
        "id": "b5",
        "title": "The Order of the Phoenix"
      },
      {
        "id": "b6",
        "title": "The Half-Blood Prince"
      },
      {
        "id": "b7",
        "title": "The Deathly Hallows"
      }
    ]
  },
  "movies": {
    "name": "Movies",
    "part": "Part",
    "items": [
      {
        "id": "m1",
        "title": "The Sorcerer's Stone",
        "file": "questions/m1.json",
        "parts": [
          "The Cupboard Under the Stairs",
          "Letters and a Late-Night Visitor",
          "Diagon Alley",
          "The Hogwarts Express",
          "The Sorting Ceremony",
          "First Lessons and the Remembrall",
          "The Troll in the Dungeon",
          "Quidditch",
          "Christmas and the Mirror",
          "Norbert and the Dark Forest",
          "Through the Trapdoor",
          "The Man with Two Faces"
        ]
      },
      {
        "id": "m2",
        "title": "The Chamber of Secrets",
        "file": "questions/m2.json",
        "parts": [
          "Dobby's Warning",
          "The Burrow",
          "Trouble in Diagon Alley",
          "The Flying Car",
          "Pixies, Mandrakes and Slugs",
          "The Writing on the Wall",
          "The Rogue Bludger and the Dueling Club",
          "Polyjuice Potion",
          "Tom Riddle's Diary",
          "Follow the Spiders",
          "Into the Chamber",
          "The Heir of Slytherin"
        ]
      },
      {
        "id": "m3",
        "title": "The Prisoner of Azkaban",
        "file": "questions/m3.json",
        "parts": [
          "Aunt Marge's Big Mistake",
          "The Knight Bus",
          "Dementors on the Train",
          "Tea Leaves and a Hippogriff",
          "The Boggart in the Wardrobe",
          "Page 394",
          "The Marauder's Map",
          "Lessons in the Dark",
          "Buckbeak's Last Day",
          "The Shrieking Shack",
          "Turning Back Time",
          "A Patronus and a Farewell"
        ]
      },
      {
        "id": "m4",
        "title": "The Goblet of Fire",
        "file": "questions/m4.json",
        "parts": [
          "The Riddle House and the Portkey",
          "The Quidditch World Cup",
          "The Triwizard Tournament",
          "The Unforgivable Curses",
          "The Goblet Chooses",
          "Friends, Enemies and Dragons",
          "The First Task",
          "Finding a Partner",
          "The Yule Ball",
          "The Egg and the Black Lake",
          "Memories and the Maze",
          "The Graveyard"
        ]
      },
      {
        "id": "m5",
        "title": "The Order of the Phoenix",
        "file": "questions/m5.json",
        "parts": [
          "Dementors in the Tunnel",
          "Number Twelve, Grimmauld Place",
          "The Hearing",
          "A New Teacher",
          "I Must Not Tell Lies",
          "Dumbledore's Army",
          "Christmas and the Snake",
          "Caught in the Act",
          "Umbridge in Charge",
          "Into the Forest",
          "The Department of Mysteries",
          "The Only One He Ever Feared"
        ]
      },
      {
        "id": "m6",
        "title": "The Half-Blood Prince",
        "file": "questions/m6.json",
        "parts": [
          "The Café and the Armchair",
          "The Unbreakable Vow",
          "The Twins' Shop and the Train",
          "The Half-Blood Prince",
          "The Cursed Necklace",
          "Lucky Ron",
          "Slughorn's Party",
          "Christmas at the Burrow",
          "Love Potion and Poison",
          "Sectumsempra and Liquid Luck",
          "The Cave",
          "The Tower"
        ]
      },
      {
        "id": "m7",
        "title": "The Deathly Hallows, Part 1",
        "file": "questions/m7.json",
        "parts": [
          "Goodbye to Home",
          "The Seven Potters",
          "The Wedding",
          "Hiding in London",
          "Inside the Ministry",
          "In the Woods",
          "Just the Two of Them",
          "Godric's Hollow",
          "The Silver Doe",
          "The Tale of the Three Brothers",
          "Caught by the Snatchers",
          "Dobby's Farewell"
        ]
      },
      {
        "id": "m8",
        "title": "The Deathly Hallows, Part 2",
        "file": "questions/m8.json",
        "parts": [
          "Plans by the Sea",
          "The Bank Break-In",
          "A Secret Way In",
          "Back at School",
          "Getting Ready to Fight",
          "The Lost Crown",
          "The Death of Snape",
          "Snape's Secret",
          "Into the Forest Once More",
          "The White Station",
          "The Last Fight",
          "Nineteen Years Later"
        ]
      }
    ]
  }
};
