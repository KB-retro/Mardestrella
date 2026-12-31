#pragma once

#include <dlfcn.h>
#include <cstddef>
#include <cstdint>
#include <string>

namespace il2cpp {

using Domain = void;
using Assembly = void;
using Image = void;
using Class = void;
using Field = void;
using String = void;
using Object = void;

struct MethodInfo {
    void* methodPointer;
};

struct Exports {
    Domain* (*domain_get)() = nullptr;
    const Assembly** (*domain_get_assemblies)(const Domain* domain, std::size_t* size) = nullptr;
    const Image* (*assembly_get_image)(const Assembly* assembly) = nullptr;
    Class* (*class_from_name)(const Image* image, const char* namespaze, const char* name) = nullptr;
    const MethodInfo* (*class_get_method_from_name)(Class* klass, const char* name, int argsCount) = nullptr;
    Field* (*class_get_field_from_name)(Class* klass, const char* name) = nullptr;
    std::size_t (*field_get_offset)(Field* field) = nullptr;
    void* (*resolve_icall)(const char* name) = nullptr;
    Class* (*object_get_class)(Object* obj) = nullptr;
    bool (*class_is_assignable_from)(Class* klass, Class* oklass) = nullptr;
    int32_t (*string_length)(String* str) = nullptr;
    const uint16_t* (*string_chars)(String* str) = nullptr;
    void* (*thread_attach)(Domain* domain) = nullptr;
    void (*thread_detach)(void* thread) = nullptr;
    // Optional helpers (loaded if exported, do not fail Load() if missing)
    Class* (*class_get_parent)(Class* klass) = nullptr;
    int (*field_get_flags)(Field* field) = nullptr;
    void (*field_static_get_value)(Field* field, void* value) = nullptr;
    void (*field_static_set_value)(Field* field, void* value) = nullptr;
    uint32_t (*array_length)(void* arr) = nullptr;
    String* (*string_new)(const char* str) = nullptr;
};

inline Exports g{};

inline bool Load(void* handle) {
    if (!handle) return false;
    auto sym = [handle](const char* name) -> void* { return dlsym(handle, name); };
    g.domain_get = reinterpret_cast<decltype(g.domain_get)>(sym("il2cpp_domain_get"));
    g.domain_get_assemblies = reinterpret_cast<decltype(g.domain_get_assemblies)>(sym("il2cpp_domain_get_assemblies"));
    g.assembly_get_image = reinterpret_cast<decltype(g.assembly_get_image)>(sym("il2cpp_assembly_get_image"));
    g.class_from_name = reinterpret_cast<decltype(g.class_from_name)>(sym("il2cpp_class_from_name"));
    g.class_get_method_from_name = reinterpret_cast<decltype(g.class_get_method_from_name)>(sym("il2cpp_class_get_method_from_name"));
    g.class_get_field_from_name = reinterpret_cast<decltype(g.class_get_field_from_name)>(sym("il2cpp_class_get_field_from_name"));
    g.field_get_offset = reinterpret_cast<decltype(g.field_get_offset)>(sym("il2cpp_field_get_offset"));
    g.resolve_icall = reinterpret_cast<decltype(g.resolve_icall)>(sym("il2cpp_resolve_icall"));
    g.object_get_class = reinterpret_cast<decltype(g.object_get_class)>(sym("il2cpp_object_get_class"));
    g.class_is_assignable_from = reinterpret_cast<decltype(g.class_is_assignable_from)>(sym("il2cpp_class_is_assignable_from"));
    g.string_length = reinterpret_cast<decltype(g.string_length)>(sym("il2cpp_string_length"));
    g.string_chars = reinterpret_cast<decltype(g.string_chars)>(sym("il2cpp_string_chars"));
    g.thread_attach = reinterpret_cast<decltype(g.thread_attach)>(sym("il2cpp_thread_attach"));
    g.thread_detach = reinterpret_cast<decltype(g.thread_detach)>(sym("il2cpp_thread_detach"));
    // Optional
    g.class_get_parent = reinterpret_cast<decltype(g.class_get_parent)>(sym("il2cpp_class_get_parent"));
    g.field_get_flags = reinterpret_cast<decltype(g.field_get_flags)>(sym("il2cpp_field_get_flags"));
    g.field_static_get_value = reinterpret_cast<decltype(g.field_static_get_value)>(sym("il2cpp_field_static_get_value"));
    g.field_static_set_value = reinterpret_cast<decltype(g.field_static_set_value)>(sym("il2cpp_field_static_set_value"));
    g.array_length = reinterpret_cast<decltype(g.array_length)>(sym("il2cpp_array_length"));
    g.string_new = reinterpret_cast<decltype(g.string_new)>(sym("il2cpp_string_new"));

    return g.domain_get && g.domain_get_assemblies && g.assembly_get_image &&
           g.class_from_name && g.class_get_method_from_name &&
           g.class_get_field_from_name && g.field_get_offset &&
           g.resolve_icall && g.object_get_class &&
           g.class_is_assignable_from && g.string_length &&
           g.string_chars && g.thread_attach;
}

inline Class* FindClass(const char* ns, const char* name) {
    if (!g.domain_get) return nullptr;
    Domain* domain = g.domain_get();
    if (!domain) return nullptr;
    std::size_t count = 0;
    const Assembly** assemblies = g.domain_get_assemblies(domain, &count);
    if (!assemblies) return nullptr;
    for (std::size_t i = 0; i < count; ++i) {
        const Image* img = g.assembly_get_image(assemblies[i]);
        if (!img) continue;
        Class* klass = g.class_from_name(img, ns, name);
        if (klass) return klass;
    }
    return nullptr;
}

inline void* FindMethodPtr(Class* klass, const char* name, int argsCount) {
    if (!klass) return nullptr;
    const MethodInfo* mi = g.class_get_method_from_name(klass, name, argsCount);
    if (!mi) return nullptr;
    return mi->methodPointer;
}

inline bool FindFieldOffset(Class* klass, const char* name, std::size_t& outOffset) {
    if (!klass) return false;
    Field* f = g.class_get_field_from_name(klass, name);
    if (!f) return false;
    outOffset = g.field_get_offset(f);
    return true;
}

inline bool FindFieldOffsetHierarchy(Class* klass, const char* name, std::size_t& outOffset) {
    Class* cur = klass;
    for (int depth = 0; depth < 6 && cur; ++depth) {
        Field* f = g.class_get_field_from_name(cur, name);
        if (f) {
            outOffset = g.field_get_offset(f);
            return true;
        }
        cur = g.class_get_parent ? g.class_get_parent(cur) : nullptr;
    }
    return false;
}

inline bool IsFieldStatic(Field* f) {
    return f && g.field_get_flags && (g.field_get_flags(f) & 0x0010) != 0;
}

inline void* GetManagerInstance(Class* managerCls) {
    if (!managerCls || !g.class_get_field_from_name || !g.field_static_get_value) return nullptr;
    Class* cur = managerCls;
    for (int depth = 0; depth < 3 && cur; ++depth) {
        Field* f = g.class_get_field_from_name(cur, "instance");
        if (f && IsFieldStatic(f)) {
            void* out = nullptr;
            g.field_static_get_value(f, &out);
            return out;
        }
        cur = g.class_get_parent ? g.class_get_parent(cur) : nullptr;
    }
    return nullptr;
}

inline bool IsInstanceOf(Object* obj, Class* target) {
    if (!obj || !target) return false;
    Class* c = g.object_get_class(obj);
    return c && g.class_is_assignable_from(target, c);
}

inline std::string StringToUtf8(String* s) {
    if (!s) return {};
    int32_t len = g.string_length(s);
    const uint16_t* chars = g.string_chars(s);
    if (len <= 0 || !chars) return {};
    std::string out;
    out.reserve(static_cast<std::size_t>(len));
    for (int32_t i = 0; i < len; ++i) {
        uint16_t ch = chars[i];
        if (ch < 0x80) {
            out.push_back(static_cast<char>(ch));
        } else if (ch < 0x800) {
            out.push_back(static_cast<char>(0xC0 | (ch >> 6)));
            out.push_back(static_cast<char>(0x80 | (ch & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xE0 | (ch >> 12)));
            out.push_back(static_cast<char>(0x80 | ((ch >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (ch & 0x3F)));
        }
    }
    return out;
}

} // namespace il2cpp
