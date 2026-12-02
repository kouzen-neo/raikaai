package com.raikaai.app.ui.a2ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class A2uiSurfaceEngineTest {
    @Test
    fun parsesSurfaceComponentsDataModelAndActions() {
        val json =
            """
            [
              {"version":"v0.9","createSurface":{"surfaceId":"deploy_form","root":"root"}},
              {"version":"v0.9","updateDataModel":{"surfaceId":"deploy_form","contents":{"env":"staging","dryRun":true}}},
              {"version":"v0.9","updateComponents":{"surfaceId":"deploy_form","components":[
                {"id":"root","component":"Column","children":["title","env_input","dry_switch","submit_btn"]},
                {"id":"title","component":"Text","text":"Deploy Config","usageHint":"h2"},
                {"id":"env_input","component":"TextField","label":"Environment","value":{"path":"/env"}},
                {"id":"dry_switch","component":"Switch","label":"Dry Run","checked":{"path":"/dryRun"}},
                {"id":"submit_btn","component":"Button","label":"Run","action":{"name":"run_deploy","context":{"env":{"path":"/env"},"mode":"manual"}}}
              ]}}
            ]
            """.trimIndent()

        assertTrue(A2uiSurfaceEngine.looksLikeA2uiJson(json))
        val model = A2uiSurfaceEngine.parse(json)
        assertNotNull(model)
        model!!
        assertEquals("deploy_form", model.surfaceId)
        assertEquals("root", model.rootId)
        assertEquals(5, model.components.size)
        assertEquals("staging", model.initialData["env"])
        assertEquals(true, model.initialData["dryRun"])
        val btn = model.components["submit_btn"]!!
        assertEquals("run_deploy", btn.action?.name)
        assertEquals(listOf("env"), btn.action?.contextKeys)
        assertEquals("manual", btn.action?.staticContext?.get("mode"))
    }

    @Test
    fun rejectsInvalidOrNonComponentJsonAndCapsComponents() {
        assertNull(A2uiSurfaceEngine.parse(""))
        assertNull(A2uiSurfaceEngine.parse("{not valid json"))
        assertFalse(A2uiSurfaceEngine.looksLikeA2uiJson("""{"hello":"world"}"""))

        val many = (1..90).joinToString(",") { """{"id":"c$it","component":"Text","text":"t$it"}""" }
        val oversized = """{"surfaceId":"big","components":[$many]}"""
        val parsed = A2uiSurfaceEngine.parse(oversized)
        assertNotNull(parsed)
        assertEquals(A2uiSurfaceEngine.MAX_COMPONENTS, parsed!!.components.size)
    }
}
