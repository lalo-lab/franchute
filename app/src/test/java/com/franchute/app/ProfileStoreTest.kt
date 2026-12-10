package com.franchute.app

import com.franchute.app.tutor.Profile
import com.franchute.app.tutor.ProfileStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** El progreso del alumno nunca se pierde: ni con archivo dañado ni guardando un perfil vacío encima. */
class ProfileStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun stored(unit: Int): ProfileStore {
        val f = File(tmp.root, "perfil.json")
        val s = ProfileStore(f)
        s.save(Profile().apply { name = "Alumno"; unitIndex = unit })
        return s
    }

    @Test fun guardaYCarga() {
        val s = stored(5)
        assertEquals(5, s.load().unitIndex)
    }

    @Test fun archivoDanadoUsaRespaldo() {
        val s = stored(3)
        s.save(Profile().apply { name = "Alumno"; unitIndex = 4 })   // el 3 queda de respaldo
        File(tmp.root, "perfil.json").writeText("{basura")
        assertEquals(3, s.load().unitIndex)
        // y el archivo dañado queda guardado aparte
        assert(tmp.root.listFiles()!!.any { it.name.startsWith("perfil.json.danado-") })
    }

    @Test fun perfilVacioNoPisaElProgreso() {
        val s = stored(7)
        s.save(Profile())   // sin nombre: no debe sobrescribir
        assertEquals(7, s.load().unitIndex)
    }

    @Test fun camposNuevosODesconocidosNoRompen() {
        val f = File(tmp.root, "perfil.json")
        f.writeText("""{"name":"Alumno","unitIndex":2,"campoDelFuturo":123}""")
        assertEquals(2, ProfileStore(f).load().unitIndex)
    }
}
