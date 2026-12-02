package com.masterenglish.api.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** JSON schema sent to the provider. Server-side validation remains authoritative. */
final class AiTutorOutputSchema {
    private AiTutorOutputSchema() {}

    static JsonNode jsonSchema(ObjectMapper mapper) {
        ObjectNode root = mapper.createObjectNode();
        root.put("type", "object");
        root.put("additionalProperties", false);
        ObjectNode properties = root.putObject("properties");
        string(properties, "summary", 1200);
        string(properties, "mistakeAnalysis", 2000);
        string(properties, "correctAnswerReason", 2000);
        string(properties, "learningTip", 1200);
        string(properties, "verifiedCorrectOptionLabel", 20);
        ObjectNode optionAnalysis = properties.putObject("optionAnalysis");
        optionAnalysis.put("type", "array");
        optionAnalysis.put("maxItems", 8);
        ObjectNode optionItem = optionAnalysis.putObject("items");
        optionItem.put("type", "object");
        optionItem.put("additionalProperties", false);
        ObjectNode optionProperties = optionItem.putObject("properties");
        string(optionProperties, "label", 20);
        string(optionProperties, "reason", 1200);
        required(optionItem, "label", "reason");
        ObjectNode keyConcepts = properties.putObject("keyConcepts");
        keyConcepts.put("type", "array");
        keyConcepts.put("maxItems", 6);
        ObjectNode conceptItem = keyConcepts.putObject("items");
        conceptItem.put("type", "object");
        conceptItem.put("additionalProperties", false);
        ObjectNode conceptProperties = conceptItem.putObject("properties");
        string(conceptProperties, "name", 120);
        string(conceptProperties, "explanation", 800);
        ObjectNode example = conceptProperties.putObject("example");
        ArrayNode exampleTypes = example.putArray("type");
        exampleTypes.add("string");
        exampleTypes.add("null");
        example.put("maxLength", 300);
        required(conceptItem, "name", "explanation", "example");
        ObjectNode evidenceReferences = properties.putObject("evidenceReferences");
        evidenceReferences.put("type", "array");
        evidenceReferences.put("maxItems", 8);
        ObjectNode evidenceItem = evidenceReferences.putObject("items");
        evidenceItem.put("type", "object");
        evidenceItem.put("additionalProperties", false);
        ObjectNode evidenceProperties = evidenceItem.putObject("properties");
        string(evidenceProperties, "materialKey", 120);
        ObjectNode anchor = evidenceProperties.putObject("anchor");
        ArrayNode anchorTypes = anchor.putArray("type");
        anchorTypes.add("string");
        anchorTypes.add("null");
        anchor.put("maxLength", 120);
        required(evidenceItem, "materialKey", "anchor");
        stringArray(properties, "limitations", 8, 300);
        required(
                root,
                "summary",
                "mistakeAnalysis",
                "correctAnswerReason",
                "optionAnalysis",
                "keyConcepts",
                "evidenceReferences",
                "learningTip",
                "limitations",
                "verifiedCorrectOptionLabel");
        return root;
    }

    private static void string(ObjectNode properties, String name, int maxLength) {
        ObjectNode property = properties.putObject(name);
        property.put("type", "string");
        property.put("maxLength", maxLength);
    }

    private static void stringArray(
            ObjectNode properties, String name, int maxItems, int maxLength) {
        ObjectNode property = properties.putObject(name);
        property.put("type", "array");
        property.put("maxItems", maxItems);
        ObjectNode item = property.putObject("items");
        item.put("type", "string");
        item.put("maxLength", maxLength);
    }

    private static void required(ObjectNode node, String... names) {
        ArrayNode required = node.putArray("required");
        for (String name : names) {
            required.add(name);
        }
    }
}
