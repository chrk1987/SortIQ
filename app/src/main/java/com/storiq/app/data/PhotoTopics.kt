package com.storiq.app.data

/**
 * What a forwarded photo is about, from two on-device signals: the objects ML Kit sees in it
 * ("Necklace", "Textile", "Wheel") and clue words in its text or QR code ("₹", "sq ft",
 * "916 gold", a phone number, a link). The labeller knows no "saree" or "bangle", but catalogue
 * forwards nearly always carry text, and the two together are reliable.
 */
object PhotoTopics {
  /** Bump when the clue rules change: photos read with older rules are read again. */
  const val CLUES_VERSION = 6

  private val CAMERA_NAME = Regex("""^(img_\d|img\d{8}|dsc|pxl_|mvimg|\d{8}_\d{6}|ar\d{5,}|dcim|photo_\d{4})""", RegexOption.IGNORE_CASE)

  /** A camera original someone shared (big, or a camera's file name), not a made-for-forwarding picture. */
  fun looksLikeCameraPhoto(name: String, width: Int, height: Int): Boolean =
    width.toLong() * height > 5_000_000L || CAMERA_NAME.containsMatchIn(name)

  enum class Topic(val label: String) {
    JEWELLERY("Jewellery"),
    CLOTHES("Sarees & clothes"),
    VEHICLES("Cars & bikes"),
    PROPERTY("Property"),
    FOOD("Food"),
    HOME("Home & gadgets"),
    DEVOTIONAL("Devotional"),
    JOBS("Job ads"),
    SALE("Sale ads"),
    LINKS("Links & QR codes")
  }

  /** Clue tags kept per photo (comma-separated in the cache). */
  object Clue {
    const val PRICE = "price"
    const val PHONE = "phone"
    const val LINK = "link"
    const val QR = "qr"
    const val QR_UPI = "upi"
    const val PROPERTY = "property"
    const val VEHICLE = "vehicle"
    const val GOLD = "gold"
    const val CLOTH = "cloth"
    const val FOOD = "food"
    const val DEVOTIONAL = "devotional"
    /** Job vacancy and hiring posters. */
    const val JOB = "job"
    /** Payment receipts, bank messages, bills: always personal. */
    const val PAYMENT = "payment"
    /** One-time codes: OTPs and verification codes (only useful for a few minutes). */
    const val OTP = "otp"
    /** Order and delivery updates: shipped, out for delivery, arriving. */
    const val DELIVERY = "delivery"
    /** An identity document: tagged "idcard:aadhaar", "idcard:pan", "idcard:passport", "idcard:licence", "idcard:voter", "idcard:card". */
    const val ID_CARD = "idcard"
    /** A travel / event ticket or pass; its latest date is kept as "date:yyyymmdd". */
    const val TICKET = "ticket"
    const val DATE = "date"
  }

  /** What kind of ID a photo shows, from its clue tags; null when it isn't one. */
  fun idKind(clues: Set<String>): String? = clues.firstOrNull { it.startsWith(Clue.ID_CARD) }?.let {
    when (it.substringAfter(':', "")) {
      "aadhaar" -> "Aadhaar card"; "pan" -> "PAN card"; "passport" -> "Passport"; "licence" -> "Driving licence"
      "voter" -> "Voter ID"; "card" -> "Bank card"; else -> "ID document"
    }
  }

  /** The latest date read on a ticket (ms, local midnight), or null. */
  fun ticketDate(clues: Set<String>): Long? {
    if (Clue.TICKET !in clues) return null
    val d = clues.firstOrNull { it.startsWith(Clue.DATE + ":") }?.substringAfter(':') ?: return null
    return runCatching { java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).parse(d)?.time }.getOrNull()
  }

  /** Only the private signals (ID, ticket, its date): kept for photos with faces, which stay personal. */
  fun privateOnly(clues: Set<String>): Set<String> =
    clues.filter { it.startsWith(Clue.ID_CARD) || it == Clue.TICKET || it.startsWith(Clue.DATE + ":") }.toSet()

  private val JEWELLERY_LABELS = setOf("jewellery", "jewelry", "necklace", "chain", "bangle", "bracelet", "earrings", "earring", "ring", "pendant", "gemstone", "locket", "gold")
  /** Cloth on its own (a saree laid out, a bag): a catalogue picture by itself. */
  private val CLOTHES_LABELS = setOf("textile", "needlework", "wool", "sari", "saree", "fabric", "handbag", "bag", "sneakers", "shoe", "footwear", "sandal", "leather")
  /** Clothes someone is wearing: only with cloth or sale words (else it's a photo of a person). */
  private val WORN_LABELS = setOf("dress", "jeans", "jacket", "denim", "shorts", "outerwear", "tie", "hat", "sleeve", "skirt", "fashion", "clothing", "sunglasses")
  // Calibrated on a real phone: faces too small for the face detector still bring these labels.
  private val PEOPLE_LABELS = setOf("leisure", "community", "sitting", "standing", "fun", "smile", "crowd", "team", "muscle", "selfie",
    "party", "love", "gesture", "hair", "beard", "eyelash", "mouth", "ear", "foot", "toe", "skin", "flesh", "hand", "nail", "baby",
    "child", "wedding", "dance", "sports", "games", "event", "friendship", "happiness", "vacation")
  /** Outdoor scenes: someone's trip, not a forward. */
  private val PLACE_LABELS = setOf("road", "asphalt", "soil", "sky", "ruins", "beach", "mountain", "river", "lake", "forest", "jungle",
    "sand", "rock", "garden", "monument", "waterfall", "field", "cliff", "sunset", "cloud")
  private val VEHICLE_LABELS = setOf("vehicle", "car", "wheel", "tire", "bumper", "motorcycle", "windshield", "van", "bus", "truck", "scooter", "bicycle", "helmet")
  private val BUILDING_LABELS = setOf("building", "tower", "roof", "room", "bedroom", "house", "skyscraper", "condominium")
  private val FOOD_LABELS = setOf("food", "cuisine", "cake", "meal", "icing", "fruit", "dessert", "fast food", "baked goods", "vegetable")
  private val HOME_LABELS = setOf("television", "computer", "laptop", "furniture", "couch", "chair", "desk", "shelf", "curtain", "bed", "toy", "lipstick", "cosmetics", "perfume", "watch")
  private val DEVOTIONAL_LABELS = setOf("temple", "shrine", "idol")

  // ---------------------------------------------------------------- text clues

  private val price = Regex("""(₹|\brs\.?\s?\d|/-|\bprice\b|\boffer\b|\bdiscount\b|\d+\s?%\s?off|\bemi\b|\bcod\b|cash on delivery|free (delivery|shipping)|\border now\b|\bbook now\b|\bmrp\b|\bsale\b)""")
  private val link = Regex("""(https?://|\bwww\.|\b[a-z0-9-]+\.(com|in|net|org|co|ly|me|io|app|link)\b|\bbit\.ly\b|\bwa\.me\b|\bt\.me\b|\byoutu\.?be\b)""")
  private val property = Regex("""(\bsq\.?\s?(ft|yds?|yards?)\b|\bsft\b|\bsqft\b|\b\d\s?bhk\b|\bplots?\b|\bvilla(s)?\b|\bflats?\b|\bapartments?\b|\bacres?\b|gated community|\bpossession\b|\bdtcp\b|\bhmda\b|\brera\b|\bventure\b|\bopen plots?\b)""")
  private val vehicle = Regex("""(\bkms?\b driven|\bkm driven|\bon[- ]road\b|\bex[- ]showroom\b|\bmileage\b|\bfirst owner\b|\b1st owner\b|\bpetrol\b|\bdiesel\b|\b\d{2,4}\s?cc\b|\binsurance\b|\bmodel\s?(year|:))""")
  private val gold = Regex("""(\bgold\b|\bgrams?\b|\b\d+(\.\d+)?\s?gms?\b|\b916\b|\bkdm\b|\bhallmark|\bsilver\b|\bdiamonds?\b|\bcarat|\b\d+\s?ct\b|\bbangles?\b|\bnecklace|\bharam\b|\bjhumka|\bearrings?\b)""")
  private val cloth = Regex("""(\bsarees?\b|\bsaris?\b|\bsilk\b|\bpattu\b|\bkanchi|\bkanjeevaram|\bbanaras|\bblouse\b|\bcotton\b|\bkurtis?\b|\blehenga|\bfabric\b|\bhandloom|\bdress(es)?\b|\bfree size\b|\bsizes?\s?:|\b(s|m|l|xl|xxl)\s?,\s?(m|l|xl|xxl)\b)""")
  private val food = Regex("""(\brecipe\b|\bbiryani\b|\bmenu\b|\btiffin\b|\bcurry\b|\bsweets?\b|\bpickles?\b|\bmasala\b)""")
  private val devotional = Regex("""(\bom\b|\bjai\b|\bganesh|\bganapati|\bsai\s?baba|\bvenkateswara|\bbalaji\b|\bshiva\b|\bhanuman|\blakshmi|\bdurga\b|\btemple\b|\bblessings?\b|\bgod\b|\bswamy\b|\bdevi\b)""")
  private val jobStrong = Regex("""(\bvacanc(y|ies)\b|\bhiring\b|\bwalk[- ]?in\b|\brecruitment\b|\bjob openings?\b|\bjob alert\b|\bwe are looking for\b)""")
  private val jobWeak = Regex("""(\bsalary\b|\d+\s?\+?\s?(years?|yrs?)\s?(of\s)?exp|\bqualification\b|\bfreshers?\b|\binterview\b|\bwanted\b|\bapply\b|\bcandidates?\b|\bjobs?\b|\bresume\b|\bcv\b|\bopenings?\b|\bskills?\b)""")
  // Calibrated on a real phone: UPI receipts, bank SMS photos and expense sheets carry ₹ and numbers too.
  private val payment = Regex("""(\bpaid\b|\bcredited\b|\bdebited\b|\btxn\b|\btransaction|\bneft\b|\bimps\b|\brtgs\b|\bupi\b|@(ybl|okaxis|oksbi|okhdfcbank|okicici|paytm|ibl|axl|apl|upi)\b|\ba/?c\s?(no|x)|\bbal(ance)?\b|\binvoice\b|\bgstin?\b|\bbill no|\breceipt\b|\bref\.?\s?no|\butr\b|\bpayment (successful|received|done))""")
  /** Indian mobile numbers: 10 digits starting 6-9, with or without +91 and spaces. */
  private val phone = Regex("""(?<![\d])(?:\+?91[\s-]?)?([6-9]\d{4})[\s-]?(\d{5})(?![\d@])""")

  // Identity documents. Aadhaar: 12 digits in groups of 4 with its own words; PAN: ABCDE1234F.
  private val aadhaarNo = Regex("""(?<!\d)\d{4}\s\d{4}\s\d{4}(?!\d)""")
  private val aadhaarWords = Regex("""(aadhaar|aadhar|unique identification|uidai|government of india|आधार|ఆధార్|mera aadhaar)""")
  private val panNo = Regex("""\b[A-Z]{5}\d{4}[A-Z]\b""")
  private val panWords = Regex("""(income tax department|permanent account number|\bpan\b)""")
  private val passport = Regex("""(republic of india.*passport|passport.*republic of india|\bp<ind)""", RegexOption.DOT_MATCHES_ALL)
  private val licence = Regex("""(driving licen[cs]e|\bdl no\b|transport department|union of india driving)""")
  private val voter = Regex("""(election commission of india|elector'?s photo identity|\bepic no\b)""")
  private val bankCard = Regex("""((?<!\d)\d{4}[\s-]\d{4}[\s-]\d{4}[\s-]\d{4}(?!\d).*(valid|thru|expires)|(valid|thru|expires).*(?<!\d)\d{4}[\s-]\d{4}[\s-]\d{4}[\s-]\d{4}(?!\d))""", RegexOption.DOT_MATCHES_ALL)
  // Tickets and passes: a travel / show booking word, then the latest date on it.
  private val ticket = Regex("""(\bpnr\b|boarding pass|e-?ticket|\birctc\b|\bredbus\b|bookmyshow|\bpaytm insider|journey date|date of journey|\bdeparture\b|\bgate\b.*\bseat\b|\bseat no|\bcoach\b.*\bberth\b|\bshow ?time\b|admit one|\bentry pass\b)""", RegexOption.DOT_MATCHES_ALL)
  private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
  private val dateNum = Regex("""(?<!\d)(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{4}|\d{2})(?!\d)""")
  private val dateDayMon = Regex("""(?<!\d)(\d{1,2})(?:st|nd|rd|th)?[\s\-]?(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[\s\-,']*(\d{4}|\d{2})(?!\d)""")
  private val dateMonDay = Regex("""\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s(\d{1,2}),?\s(\d{4})\b""")

  /** The latest plausible date written in [t] (lower case), as yyyymmdd; null when there is none. */
  internal fun latestDate(t: String, now: Long = System.currentTimeMillis()): String? {
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
    val maxYear = cal.get(java.util.Calendar.YEAR) + 2
    fun year(y: String) = y.toInt().let { if (y.length == 2) 2000 + it else it }
    val found = ArrayList<Int>()
    fun add(y: Int, m: Int, d: Int) { if (y in 2010..maxYear && m in 1..12 && d in 1..31) found += y * 10000 + m * 100 + d }
    dateNum.findAll(t).forEach { add(year(it.groupValues[3]), it.groupValues[2].toInt(), it.groupValues[1].toInt()) }
    dateDayMon.findAll(t).forEach { add(year(it.groupValues[3]), months.indexOf(it.groupValues[2]) + 1, it.groupValues[1].toInt()) }
    dateMonDay.findAll(t).forEach { add(it.groupValues[3].toInt(), months.indexOf(it.groupValues[1]) + 1, it.groupValues[2].toInt()) }
    return found.maxOrNull()?.toString()
  }

  /** Identity-document tag for [text] (original case), or null. */
  internal fun idTag(text: String): String? {
    val t = text.lowercase()
    return when {
      aadhaarNo.containsMatchIn(text) && aadhaarWords.containsMatchIn(t) -> "aadhaar"
      panNo.containsMatchIn(text) && panWords.containsMatchIn(t) -> "pan"
      passport.containsMatchIn(t) -> "passport"
      licence.containsMatchIn(t) -> "licence"
      voter.containsMatchIn(t) -> "voter"
      bankCard.containsMatchIn(t) -> "card"
      else -> null
    }
  }

  private val otp = Regex("""(\botp\b|one[- ]time (password|code|pin)|verification code|security code|\bis your (\w+ )?code\b|do not share (this|the) (code|otp))""")
  private val delivery = Regex("""(out for delivery|\bdelivered\b|\bshipped\b|arriving (today|tomorrow|by)|order (id|no|number|#)|tracking (id|no|number)|\bawb\b|track (your )?(order|package|shipment))""")

  /** Clue tags in [text] (any case) and in QR codes [qr]. */
  fun clues(text: String, qr: List<String> = emptyList()): Set<String> {
    val t = text.lowercase()
    val out = LinkedHashSet<String>()
    if (price.containsMatchIn(t)) out += Clue.PRICE
    if (phone.containsMatchIn(t)) out += Clue.PHONE
    if (link.containsMatchIn(t)) out += Clue.LINK
    if (property.containsMatchIn(t)) out += Clue.PROPERTY
    if (vehicle.containsMatchIn(t)) out += Clue.VEHICLE
    if (gold.containsMatchIn(t)) out += Clue.GOLD
    if (cloth.containsMatchIn(t)) out += Clue.CLOTH
    if (food.containsMatchIn(t)) out += Clue.FOOD
    if (devotional.containsMatchIn(t)) out += Clue.DEVOTIONAL
    if (payment.containsMatchIn(t)) out += Clue.PAYMENT
    if (otp.containsMatchIn(t)) out += Clue.OTP
    if (delivery.containsMatchIn(t)) out += Clue.DELIVERY
    if (jobStrong.containsMatchIn(t) || jobWeak.findAll(t).map { it.value }.distinct().count() >= 2) out += Clue.JOB
    idTag(text)?.let { out += "${Clue.ID_CARD}:$it" }
    if (ticket.containsMatchIn(t)) {
      out += Clue.TICKET
      latestDate(t)?.let { out += "${Clue.DATE}:$it" }
    }
    qr.forEach { v ->
      val q = v.lowercase()
      out += if (q.startsWith("upi:")) Clue.QR_UPI else Clue.QR
    }
    return out
  }

  /** The seller's number on a catalogue image (first mobile number in the text), digits only. */
  fun seller(text: String): String? = phone.find(text)?.let { it.groupValues[1] + it.groupValues[2] }

  /**
   * 64-bit fingerprint (FNV-1a) of the letters and digits in [text], or 0 when there's too little
   * text to tell pictures apart. Two receipts with the same layout but other amounts differ here.
   */
  fun textHash(text: String): Long {
    val norm = text.lowercase().filter { it.isLetterOrDigit() }
    if (norm.length < TEXT_HASH_MIN) return 0L
    var h = -0x340d631b7bdddcdbL
    norm.forEach { c -> h = (h xor c.code.toLong()) * 0x100000001b3L }
    return if (h == 0L) 1L else h
  }

  /** Fewer letters and digits than this: the picture counts as having no text. */
  const val TEXT_HASH_MIN = 20

  /** "98765 43210" → "98xxxxx210", for showing without spelling out the whole number. */
  fun maskPhone(p: String): String = if (p.length == 10) p.take(2) + "xxxxx" + p.takeLast(3) else p

  fun parseClues(s: String?): Set<String> = s.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

  private fun labelNames(labels: String): List<String> =
    labels.split(',').mapNotNull { e -> e.substringBefore(':').trim().lowercase().takeIf { it.isNotEmpty() } }

  private fun List<String>.anyIn(set: Set<String>) = any { it in set }

  /** A sale/advert: a price and a number to call, a link, or a seller's catalogue. */
  fun isAd(clues: Set<String>): Boolean =
    (Clue.PRICE in clues && (Clue.PHONE in clues || Clue.LINK in clues)) || Clue.PROPERTY in clues

  /**
   * The topic of a photo without people, or null when it isn't a forward StorIQ recognises.
   * Order matters: text that names a property or vehicle sale wins over what is pictured.
   */
  fun topicFor(labels: String, clues: Set<String>, pictureCounts: Boolean = true): Topic? {
    if (Clue.PAYMENT in clues || Clue.QR_UPI in clues) return null
    val n = labelNames(labels)
    val ad = isAd(clues)
    // What's pictured decides only for a plain forwarded picture: not people, not a trip, not a camera original.
    val pic = pictureCounts && !n.anyIn(PEOPLE_LABELS) && !n.anyIn(PLACE_LABELS)
    return when {
      // A hiring poster often shows a car, food or a building too: its words decide.
      Clue.JOB in clues -> Topic.JOBS
      Clue.PROPERTY in clues || (n.anyIn(BUILDING_LABELS) && ad) -> Topic.PROPERTY
      (pic && n.anyIn(VEHICLE_LABELS)) || Clue.VEHICLE in clues && ad || (n.anyIn(VEHICLE_LABELS) && ad) -> Topic.VEHICLES
      (pic && n.anyIn(JEWELLERY_LABELS)) || (Clue.GOLD in clues && (ad || "metal" in n || "pattern" in n)) || (n.anyIn(JEWELLERY_LABELS) && ad) -> Topic.JEWELLERY
      (pic && n.anyIn(CLOTHES_LABELS)) || (Clue.CLOTH in clues && (ad || "pattern" in n || n.anyIn(WORN_LABELS) || n.anyIn(CLOTHES_LABELS))) ||
        ((n.anyIn(CLOTHES_LABELS) || n.anyIn(WORN_LABELS)) && ad) -> Topic.CLOTHES
      (pic && n.anyIn(FOOD_LABELS)) || Clue.FOOD in clues && ad -> Topic.FOOD
      pic && n.anyIn(HOME_LABELS) -> Topic.HOME
      (pic && n.anyIn(DEVOTIONAL_LABELS) && Clue.DEVOTIONAL in clues) ||
        Clue.DEVOTIONAL in clues && ("poster" in n || "statue" in n || "art" in n) -> Topic.DEVOTIONAL
      ad -> Topic.SALE
      Clue.LINK in clues || Clue.QR in clues -> Topic.LINKS
      else -> null
    }
  }

  /** Jewellery or clothes shown on a hand or body, but clearly for sale: a catalogue, not a personal photo. */
  fun isWornForSale(topic: Topic?, clues: Set<String>, fromSeller: Boolean): Boolean =
    (topic == Topic.JEWELLERY || topic == Topic.CLOTHES) && (isAd(clues) || fromSeller)
}
