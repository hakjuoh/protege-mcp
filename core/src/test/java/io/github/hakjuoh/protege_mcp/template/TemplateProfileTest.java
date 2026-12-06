package io.github.hakjuoh.protege_mcp.template;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TemplateProfileTest {

    @Test
    void resolveAutoDetectsBothStottrAndOttrExtensions() {
        assertEquals(TemplateProfile.OTTR_1_0, TemplateProfile.resolve("auto", "templates/terms.ottr"));
        assertEquals(TemplateProfile.OTTR_1_0, TemplateProfile.resolve(null, "templates/TERMS.OTTR "));
        assertEquals(TemplateProfile.OTTR_1_0, TemplateProfile.resolve("auto", "templates/terms.stottr"));
        assertEquals(TemplateProfile.OTTR_1_0, TemplateProfile.resolve("", "templates/terms.STOTTR"));
        assertEquals(TemplateProfile.ROBOT_1_9, TemplateProfile.resolve("auto", "templates/terms.tsv"));
        assertEquals(TemplateProfile.ROBOT_1_9, TemplateProfile.resolve("auto", "templates/terms.csv"));
        assertEquals(TemplateProfile.ROBOT_1_9, TemplateProfile.resolve("robot", "templates/terms.ottr"));
    }
}
