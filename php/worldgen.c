/* PHP ZTS module. All chunk data stays inside the PocketMine process. */
#include <php.h>
#include <Zend/zend_exceptions.h>
#include <ext/standard/info.h>
#include <stdint.h>
#ifdef PHP_WIN32
# include <windows.h>
#endif

extern int ewg_generate(char *dimension, int64_t seed, int structures, int32_t x, int32_t z, void **output);
extern void ewg_release(void *output);

#ifdef EWG_TERRAFORM
extern zend_string *ewg_terraform(int64_t seed, int structures, int32_t x, int32_t z, const char *path, const char *home);
#endif

PHP_INI_BEGIN()
    PHP_INI_ENTRY("worldgen.terraform_dir", "", PHP_INI_SYSTEM, NULL)
    PHP_INI_ENTRY("worldgen.java_home", "", PHP_INI_SYSTEM, NULL)
PHP_INI_END()

ZEND_BEGIN_ARG_WITH_RETURN_TYPE_INFO_EX(arginfo_worldgen_chunk, 0, 5, IS_STRING, 0)
    ZEND_ARG_TYPE_INFO(0, dimension, IS_STRING, 0)
    ZEND_ARG_TYPE_INFO(0, seed, IS_LONG, 0)
    ZEND_ARG_TYPE_INFO(0, structures, _IS_BOOL, 0)
    ZEND_ARG_TYPE_INFO(0, x, IS_LONG, 0)
    ZEND_ARG_TYPE_INFO(0, z, IS_LONG, 0)
ZEND_END_ARG_INFO()

PHP_FUNCTION(erodia_worldgen_chunk)
{
    zend_string *dimension;
    zend_long seed, x, z;
    bool structures;
    ZEND_PARSE_PARAMETERS_START(5, 5)
        Z_PARAM_STR(dimension)
        Z_PARAM_LONG(seed)
        Z_PARAM_BOOL(structures)
        Z_PARAM_LONG(x)
        Z_PARAM_LONG(z)
    ZEND_PARSE_PARAMETERS_END();

    if (x < -1875000 || x >= 1875000 || z < -1875000 || z >= 1875000) {
        zend_value_error("Chunk outside the world border");
        RETURN_THROWS();
    }
    if (zend_string_equals_literal(dimension, "terraform")) {
#ifdef EWG_TERRAFORM
        zend_string *data = ewg_terraform(seed, structures, (int32_t)x, (int32_t)z,
            INI_STR("worldgen.terraform_dir"), INI_STR("worldgen.java_home"));
        if (data) RETURN_STR(data);
#else
        zend_throw_exception(zend_ce_exception, "This worldgen build does not include TerraformGenerator support", 0);
#endif
        RETURN_THROWS();
    }
    if (!zend_string_equals_literal(dimension, "overworld") &&
        !zend_string_equals_literal(dimension, "nether") &&
        !zend_string_equals_literal(dimension, "end")) {
        zend_argument_value_error(1, "must be overworld, nether, end or terraform");
        RETURN_THROWS();
    }

    void *result = NULL;
    int length = ewg_generate(ZSTR_VAL(dimension), seed, structures, (int32_t)x, (int32_t)z, &result);
    if (length <= 0) {
        zend_throw_exception(zend_ce_exception, result ? (char *)result : "World generation failed", 0);
        ewg_release(result);
        RETURN_THROWS();
    }
    RETVAL_STRINGL((char *)result, (size_t)length);
    ewg_release(result);
}

static const zend_function_entry worldgen_functions[] = {
    PHP_FE(erodia_worldgen_chunk, arginfo_worldgen_chunk)
    PHP_FE_END
};

PHP_MINIT_FUNCTION(worldgen)
{
#ifdef PHP_WIN32
    /* The statically linked Go runtime owns threads until process exit. */
    HMODULE module;
    if (!GetModuleHandleExA(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_PIN,
        (LPCSTR)&zm_startup_worldgen, &module)) {
        return FAILURE;
    }
#endif
    REGISTER_INI_ENTRIES();
    return SUCCESS;
}

PHP_MSHUTDOWN_FUNCTION(worldgen)
{
    UNREGISTER_INI_ENTRIES();
    return SUCCESS;
}

PHP_MINFO_FUNCTION(worldgen)
{
    php_info_print_table_start();
    php_info_print_table_row(2, "Bedrock world generation", "enabled");
#ifdef EWG_TERRAFORM
    php_info_print_table_row(2, "TerraformGenerator", "in-process JNI");
#endif
    php_info_print_table_end();
    DISPLAY_INI_ENTRIES();
}

zend_module_entry worldgen_module_entry = {
    STANDARD_MODULE_HEADER,
    "worldgen", worldgen_functions, PHP_MINIT(worldgen), PHP_MSHUTDOWN(worldgen),
    NULL, NULL, PHP_MINFO(worldgen), "0.1.0", STANDARD_MODULE_PROPERTIES
};
ZEND_GET_MODULE(worldgen)
