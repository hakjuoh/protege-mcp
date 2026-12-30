package io.github.hakjuoh.protege_mcp.core.mcp;

import java.util.List;

import io.modelcontextprotocol.modern.McpSchema;

/**
 * Pure field-by-field conversion from legacy {@code io.modelcontextprotocol.spec.McpSchema}
 * catalog records and execution results to their stateless
 * {@code io.modelcontextprotocol.modern.McpSchema} counterparts.
 */
final class ModernMcpSchemaAdapter {

    private ModernMcpSchemaAdapter() {
    }

    static McpSchema.Tool toModernTool(io.modelcontextprotocol.spec.McpSchema.Tool tool) {
        McpSchema.Tool.Builder builder = McpSchema.Tool.builder(tool.name(), tool.inputSchema());
        if (tool.title() != null) {
            builder.title(tool.title());
        }
        if (tool.description() != null) {
            builder.description(tool.description());
        }
        if (tool.outputSchema() != null) {
            builder.outputSchema(tool.outputSchema());
        }
        if (tool.annotations() != null) {
            builder.annotations(toModernToolAnnotations(tool.annotations()));
        }
        if (tool.meta() != null) {
            builder.meta(tool.meta());
        }
        if (tool.icons() != null) {
            builder.icons(toModernIcons(tool.icons()));
        }
        return builder.build();
    }

    static McpSchema.ToolAnnotations toModernToolAnnotations(
            io.modelcontextprotocol.spec.McpSchema.ToolAnnotations annotations) {
        return McpSchema.ToolAnnotations.builder()
                .title(annotations.title())
                .readOnlyHint(annotations.readOnlyHint())
                .destructiveHint(annotations.destructiveHint())
                .idempotentHint(annotations.idempotentHint())
                .openWorldHint(annotations.openWorldHint())
                .build();
    }

    static McpSchema.CallToolResult toModernCallToolResult(
            io.modelcontextprotocol.spec.McpSchema.CallToolResult result) {
        List<McpSchema.Content> content = result.content() == null
                ? List.of()
                : result.content().stream().map(ModernMcpSchemaAdapter::toModernContent).toList();
        McpSchema.CallToolResult.Builder builder = McpSchema.CallToolResult.builder()
                .content(content)
                .structuredContent(result.structuredContent())
                .meta(result.meta());
        if (result.isError() != null) {
            builder.isError(result.isError());
        }
        return builder.build();
    }

    static McpSchema.Prompt toModernPrompt(io.modelcontextprotocol.spec.McpSchema.Prompt prompt) {
        McpSchema.Prompt.Builder builder = McpSchema.Prompt.builder(prompt.name());
        if (prompt.title() != null) {
            builder.title(prompt.title());
        }
        if (prompt.description() != null) {
            builder.description(prompt.description());
        }
        if (prompt.arguments() != null) {
            builder.arguments(prompt.arguments().stream()
                    .map(ModernMcpSchemaAdapter::toModernPromptArgument)
                    .toList());
        }
        if (prompt.meta() != null) {
            builder.meta(prompt.meta());
        }
        if (prompt.icons() != null) {
            builder.icons(toModernIcons(prompt.icons()));
        }
        return builder.build();
    }

    private static McpSchema.PromptArgument toModernPromptArgument(
            io.modelcontextprotocol.spec.McpSchema.PromptArgument arg) {
        McpSchema.PromptArgument.Builder builder = McpSchema.PromptArgument.builder(arg.name());
        if (arg.title() != null) {
            builder.title(arg.title());
        }
        if (arg.description() != null) {
            builder.description(arg.description());
        }
        if (arg.required() != null) {
            builder.required(arg.required());
        }
        return builder.build();
    }

    static McpSchema.GetPromptResult toModernGetPromptResult(
            io.modelcontextprotocol.spec.McpSchema.GetPromptResult result) {
        List<McpSchema.PromptMessage> messages = result.messages() == null
                ? List.of()
                : result.messages().stream()
                        .map(m -> new McpSchema.PromptMessage(
                                toModernRole(m.role()), toModernContent(m.content())))
                        .toList();
        return new McpSchema.GetPromptResult(
                result.description(), messages, null, result.meta());
    }

    static McpSchema.Resource toModernResource(
            io.modelcontextprotocol.spec.McpSchema.Resource resource) {
        McpSchema.Resource.Builder builder = McpSchema.Resource.builder(
                resource.uri(), resource.name());
        if (resource.title() != null) {
            builder.title(resource.title());
        }
        if (resource.description() != null) {
            builder.description(resource.description());
        }
        if (resource.mimeType() != null) {
            builder.mimeType(resource.mimeType());
        }
        if (resource.size() != null) {
            builder.size(resource.size());
        }
        if (resource.annotations() != null) {
            builder.annotations(toModernAnnotations(resource.annotations()));
        }
        if (resource.meta() != null) {
            builder.meta(resource.meta());
        }
        if (resource.icons() != null) {
            builder.icons(toModernIcons(resource.icons()));
        }
        return builder.build();
    }

    static McpSchema.ReadResourceResult toModernReadResourceResult(
            io.modelcontextprotocol.spec.McpSchema.ReadResourceResult result) {
        List<McpSchema.ResourceContents> contents = result.contents() == null
                ? List.of()
                : result.contents().stream()
                        .map(ModernMcpSchemaAdapter::toModernResourceContents)
                        .toList();
        McpSchema.ReadResourceResult.Builder builder =
                McpSchema.ReadResourceResult.builder(contents);
        if (result.meta() != null) {
            builder.meta(result.meta());
        }
        return builder.build();
    }

    private static McpSchema.Content toModernContent(
            io.modelcontextprotocol.spec.McpSchema.Content content) {
        if (content instanceof io.modelcontextprotocol.spec.McpSchema.TextContent text) {
            return McpSchema.TextContent.builder(text.text())
                    .annotations(toModernAnnotations(text.annotations()))
                    .meta(text.meta())
                    .build();
        }
        if (content instanceof io.modelcontextprotocol.spec.McpSchema.ImageContent image) {
            return McpSchema.ImageContent.builder(image.data(), image.mimeType())
                    .annotations(toModernAnnotations(image.annotations()))
                    .meta(image.meta())
                    .build();
        }
        if (content instanceof io.modelcontextprotocol.spec.McpSchema.AudioContent audio) {
            return McpSchema.AudioContent.builder(audio.data(), audio.mimeType())
                    .annotations(toModernAnnotations(audio.annotations()))
                    .meta(audio.meta())
                    .build();
        }
        if (content instanceof io.modelcontextprotocol.spec.McpSchema.EmbeddedResource embedded) {
            return McpSchema.EmbeddedResource.builder(
                            toModernResourceContents(embedded.resource()))
                    .annotations(toModernAnnotations(embedded.annotations()))
                    .meta(embedded.meta())
                    .build();
        }
        if (content instanceof io.modelcontextprotocol.spec.McpSchema.ResourceLink link) {
            McpSchema.ResourceLink.Builder builder =
                    McpSchema.ResourceLink.builder(link.uri(), link.name());
            if (link.title() != null) {
                builder.title(link.title());
            }
            if (link.description() != null) {
                builder.description(link.description());
            }
            if (link.mimeType() != null) {
                builder.mimeType(link.mimeType());
            }
            if (link.size() != null) {
                builder.size(link.size());
            }
            if (link.annotations() != null) {
                builder.annotations(toModernAnnotations(link.annotations()));
            }
            if (link.meta() != null) {
                builder.meta(link.meta());
            }
            return builder.build();
        }
        throw new IllegalArgumentException(
                "Unsupported MCP content type: " + (content == null ? "null" : content.getClass().getName()));
    }

    private static McpSchema.ResourceContents toModernResourceContents(
            io.modelcontextprotocol.spec.McpSchema.ResourceContents contents) {
        if (contents instanceof io.modelcontextprotocol.spec.McpSchema.TextResourceContents text) {
            return new McpSchema.TextResourceContents(
                    text.uri(), text.mimeType(), text.text(), text.meta());
        }
        if (contents instanceof io.modelcontextprotocol.spec.McpSchema.BlobResourceContents blob) {
            return new McpSchema.BlobResourceContents(
                    blob.uri(), blob.mimeType(), blob.blob(), blob.meta());
        }
        throw new IllegalArgumentException("Unsupported MCP resource contents type: "
                + (contents == null ? "null" : contents.getClass().getName()));
    }

    private static McpSchema.Annotations toModernAnnotations(
            io.modelcontextprotocol.spec.McpSchema.Annotations annotations) {
        if (annotations == null) {
            return null;
        }
        List<McpSchema.Role> audience = annotations.audience() == null
                ? null
                : annotations.audience().stream()
                        .map(ModernMcpSchemaAdapter::toModernRole)
                        .toList();
        return McpSchema.Annotations.builder()
                .audience(audience)
                .priority(annotations.priority())
                .lastModified(annotations.lastModified())
                .build();
    }

    private static List<McpSchema.Icon> toModernIcons(
            List<io.modelcontextprotocol.spec.McpSchema.Icon> icons) {
        return icons.stream()
                .map(icon -> new McpSchema.Icon(
                        icon.src(), icon.mimeType(), icon.sizes(), icon.theme()))
                .toList();
    }

    private static McpSchema.Role toModernRole(
            io.modelcontextprotocol.spec.McpSchema.Role role) {
        if (role == null) {
            return null;
        }
        return switch (role) {
            case USER -> McpSchema.Role.USER;
            case ASSISTANT -> McpSchema.Role.ASSISTANT;
        };
    }
}
