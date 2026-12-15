package dev.digitalcloset.shared

import androidx.compose.runtime.staticCompositionLocalOf

enum class AppLanguage { ENGLISH, SPANISH }

enum class LanguagePreference(val code: String) {
    SYSTEM("system"), ENGLISH("en"), SPANISH("es");

    fun resolve(systemLanguage: String): AppLanguage = when (this) {
        ENGLISH -> AppLanguage.ENGLISH
        SPANISH -> AppLanguage.SPANISH
        SYSTEM -> if (systemLanguage.substringBefore('-').substringBefore('_').lowercase() == "es") {
            AppLanguage.SPANISH
        } else AppLanguage.ENGLISH
    }
}

/** Platform storage is injected; language choices never modify API or account data. */
class LanguagePreferenceStore(
    private val read: () -> String?,
    private val write: (String) -> Unit,
) {
    fun load(): LanguagePreference {
        val code = read()
        return LanguagePreference.entries.firstOrNull { it.code == code } ?: LanguagePreference.SYSTEM
    }

    fun save(preference: LanguagePreference) = write(preference.code)
}

enum class UiText(val english: String, val spanish: String) {
    SETTINGS("Settings", "Ajustes"),
    LANGUAGE("Language", "Idioma"),
    SYSTEM("System", "Sistema"),
    CLOSE("Close", "Cerrar"),
    SELECTED("Selected", "Seleccionado"),
    CONNECTION("Choose a local development connection", "Elige una conexión de desarrollo local"),
    EMULATOR("Android emulator", "Emulador de Android"),
    USB_PHONE("USB-connected phone", "Teléfono conectado por USB"),
    USB_HELP(
        "For a USB phone, start the API on your computer and run adb reverse tcp:8080 tcp:8080.",
        "Para un teléfono por USB, inicia la API en tu computadora y ejecuta adb reverse tcp:8080 tcp:8080.",
    ),
    CONNECTED_TITLE("Digital Closet · Connected MVP", "Digital Closet · MVP conectado"),
    CONNECT_START("Connect to the local API to get started.", "Conéctate a la API local para comenzar."),
    WORKING("Working...", "Procesando..."),
    REQUEST_FAILED("Request failed. Check your connection and try again.", "No se pudo completar la solicitud. Revisa la conexión e inténtalo de nuevo."),
    EMAIL("Email", "Correo electrónico"),
    PASSWORD("Password", "Contraseña"),
    ACCOUNT_REFRESHING("Account created. Refreshing closet...", "Cuenta creada. Actualizando el clóset..."),
    ACCOUNT_CREATED("Account created.", "Cuenta creada."),
    CREATE_ACCOUNT("Create account", "Crear cuenta"),
    LOGIN_REFRESHING("Signed in. Refreshing closet...", "Sesión iniciada. Actualizando el clóset..."),
    SIGNED_IN("Signed in.", "Sesión iniciada."),
    SIGN_IN("Sign in", "Iniciar sesión"),
    CLOSET_REFRESHED("Closet refreshed.", "Clóset actualizado."),
    REFRESH_CLOSET("Refresh closet", "Actualizar clóset"),
    GARMENT_NAME("Garment name", "Nombre de la prenda"),
    CATEGORY("Category", "Categoría"),
    TOP("Top", "Prenda superior"),
    BOTTOM("Bottom", "Prenda inferior"),
    ONE_PIECE("One-piece", "Prenda de una pieza"),
    OUTERWEAR("Outerwear", "Abrigo"),
    SHOES("Shoes", "Calzado"),
    ACCESSORY("Accessory", "Accesorio"),
    CHOOSE_PHOTO("Choose photo", "Elegir foto"),
    CHANGE_PHOTO("Photo selected · change", "Foto seleccionada · cambiar"),
    UNKNOWN_IMAGE("Unknown image type. Choose another photo.", "Tipo de imagen desconocido. Elige otra foto."),
    UNREADABLE_PHOTO("Cannot read photo. Choose another photo.", "No se puede leer la foto. Elige otra foto."),
    PHOTO_TOO_LARGE("Photo is too large. Choose an image up to 10 MiB.", "La foto es demasiado grande. Elige una imagen de hasta 10 MiB."),
    GARMENT_REFRESHING("Garment added. Refreshing closet...", "Prenda agregada. Actualizando el clóset..."),
    GARMENT_ADDED("Garment added.", "Prenda agregada."),
    UPLOAD_GARMENT("Upload and add garment", "Subir y agregar prenda"),
    NO_OUTFIT("No complete outfit yet. Add the missing pieces below.", "Aún no hay un conjunto completo. Agrega las prendas que faltan."),
    OUTFIT_READY("Outfit ready.", "Conjunto listo."),
    SUGGEST_OUTFIT("Suggest outfit", "Sugerir conjunto"),
    ADD_MORE("Add more garments to your closet.", "Agrega más prendas a tu clóset."),
    SIGNED_OUT("Signed out locally. Your session expires on the server.", "Sesión cerrada en este dispositivo. La sesión del servidor caducará."),
    LEAVE_DEVICE("Leave this device", "Salir de este dispositivo"),
    CLOSET_TAB("Closet", "Clóset"),
    ADD_TAB("Add garment", "Agregar prenda"),
    OUTFIT_TAB("Outfit", "Conjunto"),
    WARDROBE("Your wardrobe", "Tu clóset"),
    ADD_GARMENT("Add a garment", "Agrega una prenda"),
    TRY_OUTFIT("An outfit to try", "Un conjunto para probar"),
    PROTOTYPE("Prototype: sample data only", "Prototipo: solo datos de ejemplo"),
    NAME_CATEGORY("Name your garment and choose a category.", "Escribe el nombre de tu prenda y elige una categoría."),
    ADD_TO_CLOSET("Add to closet", "Agregar al clóset"),
    INCOMPLETE_DEMO("Add a top and bottom, or a one-piece, to see an outfit.", "Agrega una prenda superior e inferior, o una de una pieza, para ver un conjunto."),
    SIMPLE_COMBINATION("A simple combination from your closet", "Una combinación sencilla de tu clóset"),
    DEMO_EXPLANATION("This example pairs a complete base outfit with available shoes.", "Este ejemplo combina un conjunto base completo con el calzado disponible."),
    AUTH_FAILED("Check your email and password, then sign in again.", "Revisa tu correo y contraseña e inicia sesión de nuevo."),
    INVALID_REQUEST("Check the entered information and try again.", "Revisa la información ingresada e inténtalo de nuevo."),
    NOT_FOUND("This item is no longer available. Refresh your closet.", "Este elemento ya no está disponible. Actualiza tu clóset."),
    ACCOUNT_EXISTS("This email is already registered. Try signing in.", "Este correo ya está registrado. Intenta iniciar sesión."),
    CONFLICT("This action conflicts with the current state. Refresh and try again.", "La acción no es compatible con el estado actual. Actualiza e inténtalo de nuevo."),
    STORAGE_UNAVAILABLE("Photo storage is unavailable. Try again later.", "El almacenamiento de fotos no está disponible. Inténtalo más tarde."),
    UNSUPPORTED_IMAGE("Choose a supported JPEG, PNG or WebP image.", "Elige una imagen compatible en formato JPEG, PNG o WebP."),
    SAMPLE_SHIRT("Blue linen shirt", "Camisa azul de lino"),
    SAMPLE_JEANS("Black straight jeans", "Jeans negros de corte recto"),
    SAMPLE_SNEAKERS("White sneakers", "Zapatillas blancas"),
    SAMPLE_DRESS("Green summer dress", "Vestido verde de verano"),
    SAVED_SIMILAR("Similar to an outfit you saved.", "Similar a un conjunto que guardaste."),
    WORN_SIMILAR("Similar to an outfit you wore.", "Similar a un conjunto que usaste."),
    SAVED_PIECES("Includes pieces from an outfit you saved.", "Incluye prendas de un conjunto que guardaste."),
    WORN_PIECES("Includes pieces from an outfit you wore.", "Incluye prendas de un conjunto que usaste."),
    LIKED_PIECES("Includes pieces from an outfit you liked.", "Incluye prendas de un conjunto que te gustó."),
    MATCH_OCCASION("Matches the selected occasion.", "Combina con la ocasión seleccionada."),
    MATCH_STYLE("Matches the selected style.", "Combina con el estilo seleccionado."),
    NOT_RECENT("Includes pieces you have not worn recently.", "Incluye prendas que no has usado recientemente."),
    SHARED_TAG("Shares a style tag across its pieces.", "Sus prendas comparten una etiqueta de estilo."),
    REPEATED_COLOR("Repeats a color across its pieces.", "Repite un color en sus prendas."),
    COMPLETE_OUTFIT("A complete outfit from available closet pieces.", "Un conjunto completo con las prendas disponibles en tu clóset."),
    MISSING_BASE("Add a top and bottom, or a one-piece garment, to make a complete outfit.", "Agrega una prenda superior e inferior, o una de una pieza, para completar un conjunto."),
    MISSING_FILTER("Add garments matching the selected occasion or style, then try again.", "Agrega prendas para la ocasión o el estilo seleccionado e inténtalo de nuevo."),
    NO_FILTER_MATCH("No complete outfit matches the selected filters. Add or update closet items and try again.", "Ningún conjunto completo coincide con los filtros. Agrega o actualiza prendas e inténtalo de nuevo."),
    MISSING_ITEMS("Add the missing closet items to make a complete outfit.", "Agrega las prendas que faltan para completar un conjunto."),
    PHOTO_LOADING("Loading photo...", "Cargando foto..."),
    PHOTO_UNAVAILABLE("Photo unavailable. Try loading it again.", "Foto no disponible. Intenta cargarla de nuevo."),
    RETRY_PHOTO("Retry photo", "Volver a cargar foto"),
    EDIT_GARMENT("Edit garment", "Editar prenda"),
    SAVE_CHANGES("Save changes", "Guardar cambios"),
    CANCEL("Cancel", "Cancelar"),
    COLOR("Color name", "Nombre del color"),
    SEASON("Season", "Temporada"),
    NOTES("Notes", "Notas"),
    TAGS("Tags (comma-separated)", "Etiquetas (separadas por comas)"),
    OCCASIONS("Occasions (comma-separated)", "Ocasiones (separadas por comas)"),
    STYLES("Styles (comma-separated)", "Estilos (separados por comas)"),
    AVAILABLE("Available", "Disponible"),
    UNAVAILABLE("Unavailable", "No disponible"),
    ACTIVE("Active", "Activa"),
    ARCHIVED("Archived", "Archivada"),
    ARCHIVE("Archive", "Archivar"),
    RESTORE("Restore", "Restaurar"),
    SHOW_ARCHIVED("Show archived garments", "Ver prendas archivadas"),
    SHOW_ACTIVE("Show active garments", "Ver prendas activas"),
    EMPTY_CLOSET("No garments here yet.", "Aún no hay prendas aquí."),
    DELETE_GARMENT("Delete garment", "Eliminar prenda"),
    DELETE_PERMANENTLY("Delete permanently", "Eliminar definitivamente"),
    DELETE_WARNING(
        "This permanently deletes the garment and its photo, plus outfits and feedback that use it. This cannot be undone.",
        "Se eliminarán definitivamente la prenda y su foto, junto con los conjuntos y comentarios asociados. Esta acción no se puede deshacer.",
    ),
    GARMENT_UPDATED("Garment updated.", "Prenda actualizada."),
    GARMENT_ARCHIVED("Garment archived.", "Prenda archivada."),
    GARMENT_RESTORED("Garment restored.", "Prenda restaurada."),
    GARMENT_DELETED("Garment deleted.", "Prenda eliminada."),
}

class AppStrings(val language: AppLanguage) {
    operator fun get(text: UiText): String =
        if (language == AppLanguage.SPANISH) text.spanish else text.english

    fun demoCount(count: Int): String = if (language == AppLanguage.SPANISH) {
        if (count == 1) "1 prenda en esta demo" else "$count prendas en esta demo"
    } else {
        if (count == 1) "1 garment in this demo" else "$count garments in this demo"
    }

    fun closetCount(count: Int): String =
        if (language == AppLanguage.SPANISH) "Tu clóset ($count)" else "Your closet ($count)"

    fun category(code: String): String = when (code) {
        "top", "TOP" -> get(UiText.TOP)
        "bottom", "BOTTOM" -> get(UiText.BOTTOM)
        "one_piece", "ONE_PIECE" -> get(UiText.ONE_PIECE)
        "outerwear", "OUTERWEAR" -> get(UiText.OUTERWEAR)
        "shoes", "SHOES" -> get(UiText.SHOES)
        "accessory", "ACCESSORY" -> get(UiText.ACCESSORY)
        else -> code
    }

    fun garmentStatus(code: String): String = when (code) {
        "active" -> get(UiText.ACTIVE)
        "archived" -> get(UiText.ARCHIVED)
        "unavailable" -> get(UiText.UNAVAILABLE)
        else -> code
    }

    fun garmentName(garment: Garment): String {
        val sample = sampleGarments.firstOrNull { it.id == garment.id && it.name == garment.name }
            ?: return garment.name
        return when (sample.id) {
            "sample-1" -> get(UiText.SAMPLE_SHIRT)
            "sample-2" -> get(UiText.SAMPLE_JEANS)
            "sample-3" -> get(UiText.SAMPLE_SNEAKERS)
            "sample-4" -> get(UiText.SAMPLE_DRESS)
            else -> garment.name
        }
    }

    fun demoCategory(category: Category): String =
        if (language == AppLanguage.ENGLISH) category.label else this.category(category.name)

    /** Current server explanations are deterministic; wire payloads remain unchanged. */
    fun outfitExplanation(explanation: String): String =
        UiText.entries.firstOrNull { it.english == explanation }?.let { get(it) }
            ?: if (language == AppLanguage.ENGLISH) explanation else get(UiText.SIMPLE_COMBINATION)

    fun missingItem(item: String): String = when {
        item == "top + bottom" -> "${get(UiText.TOP)} + ${get(UiText.BOTTOM)}"
        item.startsWith("occasion:") -> if (language == AppLanguage.SPANISH) {
            "ocasión:${item.substringAfter(':')}"
        } else item
        item.startsWith("style:") -> if (language == AppLanguage.SPANISH) {
            "estilo:${item.substringAfter(':')}"
        } else item
        item.startsWith("items matching") -> get(UiText.MISSING_FILTER)
        else -> category(item)
    }
}

val LocalAppStrings = staticCompositionLocalOf { AppStrings(AppLanguage.ENGLISH) }
