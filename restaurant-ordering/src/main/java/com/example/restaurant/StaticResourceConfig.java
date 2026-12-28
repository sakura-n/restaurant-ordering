package com.example.restaurant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Paths;

@Configuration
class StaticResourceConfig implements WebMvcConfigurer {
    @Value("${app.upload-dir}")
    private String uploadDirectory;

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        var directory = Paths.get(uploadDirectory).toAbsolutePath().normalize();
        try {
            Files.createDirectories(directory);
            registry.addResourceHandler("/uploads/**").addResourceLocations(directory.toUri().toString());
        } catch (IOException e) {
            throw new UncheckedIOException("无法创建图片目录: " + directory, e);
        }
    }
}
