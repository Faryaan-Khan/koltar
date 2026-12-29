package mu.koltar.map

import kotlin.test.Test
import kotlin.test.assertEquals

class MapStyleLabelsTest {
    @Test fun readsTheLabelLayersFromTheStyleMetadata() {
        val style = """{"metadata": {"mu:label-layers": ["label-roads-mu", "label-places-rod"]},
            "layers": [{"id": "shields", "type": "symbol"}]}"""
        assertEquals(setOf("label-roads-mu", "label-places-rod"), MapStyle.labelLayerIds(style))
    }

    @Test fun fallsBackToEverySymbolLayer() {
        val style = """{"layers": [{"id": "land", "type": "fill"}, {"id": "names", "type": "symbol"}]}"""
        assertEquals(setOf("names"), MapStyle.labelLayerIds(style))
        assertEquals(emptySet(), MapStyle.labelLayerIds("not json"))
    }
}
