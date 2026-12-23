const PUZZLES = {
  // `top` is how far down the upright picture (9:16) the 4:5 jigsaw starts, as a share of its height.
  // `light` brightens a dark picture so its loose pieces can be told apart.
  jig: {
    title: "Jigsaws",
    about: "Put a picture back together",
    level: ["12 pieces", "20 pieces", "30 pieces", "42 pieces", "63 pieces"],
    grid: [[3, 4], [4, 5], [5, 6], [6, 7], [7, 9]],
    sets: [
      { id: "library", title: "The candlelit library", file: "images/library.jpg", top: 0.29, light: 1.55 },
      { id: "desk", title: "The antique desk", file: "images/desk.jpg", top: 0.13 },
      { id: "forest", title: "The misty forest", file: "images/forest.jpg", top: 0.1 }
    ]
  },
  // Each level is a list of "name = what it matches".
  pairs: {
    title: "Matching pairs",
    about: "Turn over two cards that belong together",
    level: ["4 pairs", "6 pairs", "9 pairs", "12 pairs", "12 pairs"],
    sets: [
      { id: "spells", title: "Spells", levels: [
        ["Lumos = Lights the wand", "Accio = Brings an object to you", "Alohomora = Opens locks", "Expelliarmus = Disarms someone"],
        ["Wingardium Leviosa = Makes things float", "Reparo = Mends broken things", "Nox = Puts the wand light out", "Stupefy = Stuns someone", "Riddikulus = Defeats a boggart", "Silencio = Makes someone silent"],
        ["Expecto Patronum = Calls a silver guardian", "Petrificus Totalus = Locks the whole body", "Protego = Raises a shield", "Impedimenta = Slows an attacker", "Incendio = Starts a fire", "Obliviate = Erases memories", "Sonorus = Makes a voice louder", "Densaugeo = Makes teeth grow", "Engorgio = Makes things bigger"],
        ["Muffliato = Fills ears with buzzing", "Levicorpus = Hangs people by the ankle", "Quietus = Ends a loud voice", "Aguamenti = Makes water", "Scourgify = Cleans things", "Diffindo = Cuts or tears", "Rictusempra = Tickles", "Tarantallegra = Makes legs dance", "Serpensortia = Conjures a snake", "Reducto = Blasts things apart", "Relashio = Forces a grip to let go", "Reducio = Makes things smaller"],
        ["Liberacorpus = Lets a hanging person down", "Prior Incantato = Shows a wand's last spell", "Homenum Revelio = Finds hidden people", "Deletrius = Wipes away a spell's echo", "Ferula = Makes bandages and a splint", "Orchideous = Makes a bunch of flowers", "Avis = Conjures birds", "Mobiliarbus = Moves a tree", "Point Me = Turns the wand north", "Morsmordre = Sends up the Dark Mark", "Peskipiksi Pesternomi = Fails to stop pixies", "Cave Inimicum = Helps guard a camp"]
      ] },
      { id: "people", title: "People", levels: [
        ["Rubeus Hagrid = Keeper of the Keys", "Dudley Dursley = Harry's cousin", "Albus Dumbledore = Headmaster", "Hermione Granger = Daughter of dentists"],
        ["Minerva McGonagall = Turns into a cat", "Severus Snape = Head of Slytherin", "Neville Longbottom = Keeps losing his toad", "Molly Weasley = Knits sweaters", "Argus Filch = Caretaker", "Oliver Wood = Gryffindor Keeper"],
        ["Remus Lupin = Werewolf", "Gilderoy Lockhart = Proud of his smile", "Sirius Black = Harry's godfather", "Viktor Krum = Bulgarian Seeker", "Luna Lovegood = Wears radish earrings", "Cho Chang = Ravenclaw Seeker", "Rita Skeeter = Secretly a beetle", "Dolores Umbridge = Loves kitten plates", "Fleur Delacour = Marries Bill"],
        ["Filius Flitwick = Tiny Charms teacher", "Pomona Sprout = Herbology teacher", "Professor Binns = Ghost who teaches", "Nymphadora Tonks = Hates her first name", "Poppy Pomfrey = School nurse", "Madam Hooch = Flying teacher", "Ludo Bagman = Once a famous Beater", "Horace Slughorn = Loves candied pineapple", "Cornelius Fudge = Lime green bowler hat", "Lee Jordan = Quidditch commentator", "Xenophilius Lovegood = Edits The Quibbler", "Irma Pince = Librarian"],
        ["Elphias Doge = Old friend of Dumbledore", "Bathilda Bagshot = A History of Magic", "Newt Scamander = Fantastic Beasts", "Miranda Goshawk = Standard Book of Spells", "Marietta Edgecombe = Gives away the D.A.", "Broderick Bode = Killed by a potted plant", "Amos Diggory = Cedric's father", "Augusta Longbottom = Vulture on her hat", 'Barty Crouch = Says "Weatherby"', "Ted Tonks = Married Andromeda", "Ernie Prang = Drives the Knight Bus", "Mafalda Hopkirk = Warns underage wizards"]
      ] },
      { id: "creatures", title: "Creatures", levels: [
        ["Hedwig = Snowy owl", "Scabbers = Rat", "Crookshanks = Ginger cat", "Fawkes = Phoenix"],
        ["Fluffy = Three-headed dog", "Norbert = Baby dragon", "Buckbeak = Hippogriff", "Aragog = Giant spider", "Trevor = Toad", "Fang = Hagrid's boarhound"],
        ["Pigwidgeon = Ron's tiny owl", "Nagini = Voldemort's snake", "Hermes = Percy's owl", "Mrs. Norris = Filch's cat", "Basilisk = Kills with its eyes", "Dementor = Feeds on happiness", "Niffler = Digs for treasure", "Firenze = Centaur", "Thestral = Unseen by most people"],
        ["Bowtruckle = Guards wand trees", "Grindylow = Horned water demon", "Red Cap = Lurks where blood was shed", "Kappa = Like a scaly monkey", "Hinkypunk = Leads travelers into bogs", "Cornish pixie = Bright blue pest", "Flobberworm = Eats lettuce", "Blast-Ended Skrewt = Shoots sparks to move", "Crumple-Horned Snorkack = Luna hopes to find one", "Nargle = Said to live in mistletoe", "Veela = Dances for Bulgaria", "Boggart = Becomes your worst fear"],
        ["Hungarian Horntail = Harry's dragon", "Swedish Short-Snout = Cedric's dragon", "Chinese Fireball = Krum's dragon", "Welsh Green = Fleur's dragon", "Tenebrus = Hagrid's favorite thestral", "Errol = Worn-out family owl", "Arnold = Pygmy Puff", "Mosag = Aragog's wife", "Ripper = Aunt Marge's bulldog", "Witherwings = Buckbeak's new name", "Mr. Tibbles = Mrs. Figg's cat", "Doxy = Infests curtains"]
      ] },
      { id: "things", title: "Things and places", levels: [
        ["Gringotts = Wizard bank", "Azkaban = Wizard prison", "Golden Snitch = Ends a Quidditch match", "Sorting Hat = Chooses your house"],
        ["Honeydukes = Sweet shop", "Ollivanders = Wand shop", "The Burrow = Weasley home", "Marauder's Map = Shows where people are", "Time-Turner = Takes you back in time", "Hogsmeade = Village near Hogwarts"],
        ["Mirror of Erised = Shows your deepest wish", "Howler = Shouting letter", "Floo powder = Travel by fireplace", "Pensieve = Shows memories", "Polyjuice Potion = Makes you look like another", "Veritaserum = Truth potion", "Remembrall = Red when you forget", "Portkey = Carries you by touch", "Quaffle = Ball for scoring goals"],
        ["Felix Felicis = Liquid luck", "Amortentia = Love potion", "Bezoar = Cures most poisons", "Gillyweed = Breathe underwater", "Deluminator = Puts out street lamps", "Sneakoscope = Warns of dishonest people", "Skele-Gro = Regrows bones", "Mandrake = Cures the Petrified", "Spinner's End = Snape's house", "Shell Cottage = Bill and Fleur's home", "Hog's Head = Aberforth's pub", "St. Mungo's = Wizard hospital"],
        ["Hufflepuff's cup = In the Lestrange vault", "Ravenclaw's diadem = In the Room of Requirement", "Slytherin's locket = Worn by Umbridge", "Marvolo's ring = Withers a hand", "Invisibility Cloak = Left to Ignotus's son", "Elder Wand = In Dumbledore's tomb", "Grimmauld Place = Order headquarters", "Malfoy Manor = Dobby's last rescue", "Little Hangleton = The Riddle House", "Nurmengard = Grindelwald's prison", "Eeylops = Owl shop", "Zonko's = Joke shop"]
      ] }
    ]
  },
  // Each level is five of "answer = clue".
  words: {
    title: "Word scrambles",
    about: "Unscramble five words from each book",
    level: ["Short words", "Longer words", "Long words", "Rare words", "Full names and phrases"],
    sets: [
      { id: "b1", title: "The Sorcerer's Stone", levels: [
        ["Wand = A wizard needs one to cast spells", "Broom = You ride one to play Quidditch", "Troll = It gets into the school on Halloween", "Fluffy = Hagrid's three-headed dog", "Hedwig = Harry's snowy owl"],
        ["Muggle = A person with no magic", "Hagrid = He brings Harry his school letter in person", "Scabbers = Ron's old pet rat", "Norbert = The baby dragon that hatches in a hut", "Seeker = The player who chases the Snitch"],
        ["Gringotts = The bank run by goblins", "Dumbledore = The headmaster of Hogwarts", "Ollivander = He sells Harry his wand", "Quirrell = The nervous teacher in a turban", "Bludger = A ball that tries to knock players off their brooms"],
        ["Alohomora = The charm that opens a locked door", "Remembrall = Neville's grandmother sends him one", "Wingardium = The first word of the charm that makes a feather fly", "Wolfsbane = Another name for monkshood", "Knickerbocker = A ____ glory is the dessert Harry finishes at the zoo"],
        ["Devil's Snare = The plant that hates light", "Nicolas Flamel = The only known maker of the Stone", "Dedalus Diggle = He once bowed to Harry in a shop", "Bloody Baron = The only one Peeves is afraid of", "Petrificus Totalus = Hermione uses it to stop Neville"]
      ] },
      { id: "b2", title: "The Chamber of Secrets", levels: [
        ["Dobby = The house-elf who warns Harry", "Diary = Ginny writes in one that answers back", "Errol = The Weasleys' worn-out owl", "Snake = The animal Harry can talk to", "Myrtle = The ghost who haunts a girls' bathroom"],
        ["Fawkes = Dumbledore's phoenix", "Aragog = The giant spider in the forest", "Howler = A red letter that shouts", "Burrow = The Weasley family's home", "Lockhart = The teacher who sells books about himself"],
        ["Basilisk = The monster in the Chamber", "Mandrake = A plant whose cry can kill", "Polyjuice = The potion that turns you into someone else", "Gryffindor = His sword comes out of the Sorting Hat", "Slytherin = He built the secret Chamber"],
        ["Parseltongue = The language of snakes", "Expelliarmus = The spell that disarms", "Deathday = The kind of party Nearly Headless Nick gives", "Herbology = The class held in the greenhouses", "Boomslang = Skin of this snake is stolen from Snape's office"],
        ["Whomping Willow = The flying car crashes into it", "Cornish Pixies = They wreck a Defense Against the Dark Arts class", "Ernie Macmillan = He suspects Harry, then says he is sorry", "Penelope Clearwater = Percy is secretly seeing her", "Colin Creevey = He is always taking Harry's picture"]
      ] },
      { id: "b3", title: "The Prisoner of Azkaban", levels: [
        ["Lupin = The teacher who gives Harry chocolate on the train", "Sirius = Harry's godfather", "Grim = A giant black dog that is an omen of death", "Knight = The ____ Bus picks up stranded wizards", "Prongs = The nickname of Harry's father"],
        ["Boggart = It becomes whatever you fear most", "Buckbeak = Hagrid's favorite hippogriff", "Dementor = A guard of the wizard prison", "Azkaban = The wizard prison", "Firebolt = The world-class broom Harry gets for Christmas"],
        ["Marauder = The ____'s Map shows everyone in the castle", "Hippogriff = Half eagle, half horse", "Patronus = The silver guardian that drives dementors away", "Trelawney = The teacher who predicts Harry's death", "Hogsmeade = The village third-years may visit"],
        ["Crookshanks = Hermione's cat", "Honeydukes = The sweet shop above a secret passage", "Divination = The study of seeing the future", "Riddikulus = The spell that makes a boggart funny", "Animagus = A wizard who can become an animal"],
        ["Shrieking Shack = It is said to be the most haunted building in Britain", "Peter Pettigrew = He lived as a rat for twelve years", "Time-Turner = How Hermione gets to all her classes", "Sir Cadogan = He guards Gryffindor Tower for a while", "Expecto Patronum = The words Harry practices against dementors"]
      ] },
      { id: "b4", title: "The Goblet of Fire", levels: [
        ["Cedric = The Hufflepuff champion", "Krum = The famous Seeker who comes to Hogwarts", "Goblet = The ____ of Fire picks the champions", "Fleur = The champion with a silvery veela look", "Moody = The teacher with a spinning magical eye"],
        ["Winky = The Crouch family's house-elf", "Portkey = An old boot can be one, and it carries you away", "Skeeter = Rita, the nosy reporter", "Maxime = The very tall headmistress", "Dragon = Each champion faces one in the first task"],
        ["Karkaroff = The headmaster who was once a Death Eater", "Gillyweed = It lets Harry breathe in the lake", "Durmstrang = The school that arrives by ship", "Pensieve = A stone basin for looking at memories", "Triwizard = The ____ Tournament"],
        ["Beauxbatons = The school that arrives in a flying carriage", "Veritaserum = Three drops make you tell the truth", "Leprechaun = It throws gold that later vanishes", "Grindylow = A water demon that grabs Harry in the lake", "Omnioculars = Harry buys three pairs at the World Cup"],
        ["Barty Crouch = He throws out his house-elf", "Ludo Bagman = He owes the twins money", "Bertha Jorkins = She disappears on a trip to Albania", "Blast-Ended Skrewt = Hagrid's strangest classroom creature", "Priori Incantatem = What happens when brother wands fight"]
      ] },
      { id: "b5", title: "The Order of the Phoenix", levels: [
        ["Luna = The girl reading a magazine upside down", "Tonks = She can change her hair color at will", "Grawp = Hagrid's giant half brother", "Order = The secret ____ of the Phoenix", "Army = Dumbledore's ____ practices defense in secret"],
        ["Thestral = Only people who have seen death can see it", "Umbridge = The teacher in the fluffy pink cardigan", "Kreacher = The Black family's house-elf", "Prophecy = Voldemort wants one kept in a glass ball", "Percy = The Weasley who takes the Ministry's side"],
        ["Occlumency = Snape teaches Harry this way to close his mind", "Inquisitor = A new job at Hogwarts: High ____", "Kingsley = The calm Auror named Shacklebolt", "Bellatrix = The cousin who kills Sirius", "Quibbler = The magazine run by Luna's father"],
        ["Grimmauld = Number twelve, ____ Place", "Metamorphmagus = Someone born able to change how they look", "Firenze = The centaur who becomes a teacher", "Legilimency = The skill of reading minds", "Mundungus = The Order's own thief"],
        ["Mimbulus Mimbletonia = Neville's plant that squirts Stinksap", "Room of Requirement = It appears when someone really needs it", "Arabella Figg = Harry's neighbor with the cats", "Skiving Snackbox = The twins' way to get out of class", "Grubbly-Plank = She teaches while Hagrid is away"]
      ] },
      { id: "b6", title: "The Half-Blood Prince", levels: [
        ["Ring = Its curse blackens Dumbledore's hand", "Draco = He is given a secret task", "Cave = Dumbledore takes Harry to one by the sea", "Prince = The Half-Blood ____", "Locket = The one they bring back turns out to be fake"],
        ["Horcrux = An object that hides part of a soul", "Gaunt = The family of Voldemort's mother", "Snape = He finally gets to teach Defense Against the Dark Arts", "Cabinet = The Death Eaters get in through a Vanishing ____", "Lavender = Ron's girlfriend for part of the year"],
        ["Slughorn = The new teacher who collects famous students", "Narcissa = Draco's mother", "Inferius = A dead body moved by Dark magic", "Greyback = The werewolf who attacks Bill", "Apparition = Students pay for lessons in this way to travel"],
        ["Amortentia = It smells like whatever you love", "Sectumsempra = Harry uses it on Draco without knowing what it does", "Levicorpus = Harry accidentally hangs Ron in the air with it", "Marvolo = Voldemort is named after this grandfather", "Scrimgeour = The new Minister, who looks like an old lion"],
        ["Felix Felicis = It gives Harry a perfectly lucky evening", "Unbreakable Vow = Snape makes one with Draco's mother", "Romilda Vane = Her chocolates were meant for Harry", "Hepzibah Smith = She shows Tom Riddle her treasures", "Borgin and Burkes = Tom Riddle's first job was here"]
      ] },
      { id: "b7", title: "The Deathly Hallows", levels: [
        ["Tent = Harry, Ron and Hermione live in one", "Cloak = The third brother gets one from Death", "Stone = The second brother gets one from Death", "Elder = The ____ Wand", "Sword = Harry finds one in a frozen pool"],
        ["Hallows = Three objects that make you master of Death", "Griphook = The goblin who helps them rob a bank", "Nagini = Neville kills this snake", "Snatcher = Someone who hunts runaways for gold", "Godric = Harry's parents are buried in ____'s Hollow"],
        ["Bathilda = The old historian who is not what she seems", "Deluminator = Dumbledore leaves this to Ron", "Aberforth = The brother with the goats", "Ravenclaw = Her diadem was lost for centuries", "Potterwatch = The secret radio show"],
        ["Xenophilius = He wears the sign of the Hallows to a wedding", "Grindelwald = He stole the Elder Wand as a young man", "Fiendfyre = The fire that destroys the diadem", "Gregorovitch = The wandmaker Voldemort hunts down", "Undetectable = The kind of Extension Charm on a beaded bag"],
        ["Elphias Doge = He writes a fond obituary for Dumbledore", "Ignotus Peverell = The third brother, whose grave has the sign of the Hallows", "Shell Cottage = Dobby is buried there", "King's Cross = Harry thinks the white, empty place looks like it", "Dirk Cresswell = He is on the run with Ted Tonks"]
      ] }
    ]
  }
};
