package max.plus.frp.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.appcompat.widget.Toolbar;

import com.afollestad.materialdialogs.MaterialDialog;
import max.plus.frp.ConfigFileStore;
import max.plus.frp.R;
import max.plus.frp.TlsConfigHelper;
import max.plus.frp.database.FrpcDatabase;
import max.plus.frp.database.FrpsDatabase;
import max.plus.frp.database.Config;
import com.github.ahmadaghazadeh.editor.widget.CodeEditor;
import com.jeremyliao.liveeventbus.LiveEventBus;

import java.util.UUID;

import butterknife.BindView;
import butterknife.ButterKnife;
import io.reactivex.Completable;
import io.reactivex.CompletableObserver;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;
import java.io.File;

public class IniEditActivity extends AppCompatActivity {

    public static final String INTENT_EDIT_INI = "INTENT_EDIT_INI";
    @BindView(R.id.editText)
    CodeEditor editText;
    @BindView(R.id.toolbar)
    Toolbar toolbar;

    private Config config;
    private static final String[] SUPPORTED_FORMATS = {"ini", "toml", "yaml", "json"};

    private static final int REQUEST_CODE_CERT_FILE = 1001;
    private static final int REQUEST_CODE_KEY_FILE = 1002;
    private static final int REQUEST_CODE_CA_FILE = 1003;

    private MaterialDialog currentTlsDialog;
    private TlsConfigHelper currentTlsHelper;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ini_edit);
        ButterKnife.bind(this);
        initToolbar();

        LiveEventBus.get(INTENT_EDIT_INI, Config.class).observeSticky(this, value -> {
            config = value;
            editText.setText(config.getCfg(), 1);
            toolbar.setTitle(TextUtils.isEmpty(config.getName()) ? getString(R.string.noName) : config.getName());
        });


    }


    private void initToolbar() {
        setSupportActionBar(toolbar);
        getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        toolbar.setNavigationOnClickListener(v -> finish());
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        switch (item.getItemId()) {
            case R.id.action_template:
                Intent templateIntent = new Intent(IniEditActivity.this, TemplateActivity.class);
                if (config != null && config.getFormat() != null) {
                    templateIntent.putExtra("format", config.getFormat());
                } else {
                    String inferredFormat = inferFormatFromContent(config != null ? config.getCfg() : "");
                    templateIntent.putExtra("format", inferredFormat);
                }
                startActivity(templateIntent);
                break;
            case R.id.action_tls:
                showTlsConfigDialog();
                break;
            case R.id.action_save:
                actionSave();
                break;
        }
        return super.onOptionsItemSelected(item);
    }


    private void actionSave() {
        MaterialDialog saveDialog = new MaterialDialog.Builder(this)
                .title(TextUtils.isEmpty(config.getName()) ? R.string.titleInputFileName : R.string.titleModifyFileName)
                .canceledOnTouchOutside(false)
                .autoDismiss(false)
                .negativeText(R.string.cancel)
                .positiveText(R.string.done)
                .onNegative((dialog, which) -> dialog.dismiss())
                .customView(R.layout.dialog_save_config, false)
                .onPositive((dialog, which) -> {
                    View customView = dialog.getCustomView();
                    if (customView == null) {
                        return;
                    }
                    final String oldName = config.getName();
                    final String oldFormat = config.getFormat();
                    final boolean isNewConfig = TextUtils.isEmpty(config.getUid());
                    EditText etName = customView.findViewById(R.id.et_config_name);
                    Spinner spFormat = customView.findViewById(R.id.sp_config_format);
                    String rawName = etName.getText() != null ? etName.getText().toString().trim() : "";
                    String selectedFormat = getSelectedFormat(spFormat);
                    String normalizedName = normalizeConfigName(rawName);
                    String type = MainActivity.serverType == "frps" ? "frps" : "frpc";
                    boolean isNew = TextUtils.isEmpty(config.getUid());
                    if (isNew) {
                        config.setUid(UUID.randomUUID().toString());
                    }

                    String rawCfg = editText.getText();
                    File targetFile = ConfigFileStore.getConfigFile(
                            IniEditActivity.this.getApplicationContext(),
                            type,
                            config.getUid(),
                            normalizedName,
                            selectedFormat
                    );
                    String normalizedCfg = ConfigFileStore.normalizeStorePath(rawCfg, targetFile.getParentFile());

                    config.setName(normalizedName)
                            .setCfg(normalizedCfg);
                    config.setFormat(selectedFormat);
                    Completable action;
                    if(MainActivity.serverType=="frps"){
                    action =
                            isNew ?
                            FrpsDatabase.getInstance(IniEditActivity.this)
                                    .configDao()
                                    .insert(config) :
                            FrpsDatabase.getInstance(IniEditActivity.this)
                                    .configDao()
                                    .update(config);
                    }else{
                    action =
                            isNew ?
                            FrpcDatabase.getInstance(IniEditActivity.this)
                                    .configDao()
                                    .insert(config) :
                            FrpcDatabase.getInstance(IniEditActivity.this)
                                    .configDao()
                                    .update(config);
                    }
                    action
                            .subscribeOn(Schedulers.io())
                            .observeOn(AndroidSchedulers.mainThread())
                            .subscribe(new CompletableObserver() {
                                @Override
                                public void onSubscribe(@NonNull Disposable d) {

                                }

                                @Override
                                public void onComplete() {
                                    try {
                                        java.io.File newFile = ConfigFileStore.writeConfigAtomic(
                                                IniEditActivity.this.getApplicationContext(),
                                                type,
                                                config.getUid(),
                                                config.getName(),
                                                config.getFormat(),
                                                config.getCfg()
                                        );
                                        // 改名/改格式后，清理旧文件，保证每条配置仅保留一份文件
                                        if (!isNewConfig) {
                                            java.io.File oldFile = ConfigFileStore.getConfigFile(
                                                    IniEditActivity.this.getApplicationContext(),
                                                    type,
                                                    config.getUid(),
                                                    oldName,
                                                    oldFormat
                                            );
                                            if (!oldFile.equals(newFile) && oldFile.exists()) {
                                                oldFile.delete();
                                            }
                                        }
                                    } catch (Exception e) {
                                        Toast.makeText(IniEditActivity.this, "配置已保存到数据库，但写入文件失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                                    }
                                    Toast.makeText(IniEditActivity.this.getApplicationContext(), R.string.tipSaveSuccess, Toast.LENGTH_SHORT).show();
                                    dialog.dismiss();
                                    if(MainActivity.serverType=="frps"){
                                        LiveEventBus.get(HomeFragmentFrps.EVENT_UPDATE_CONFIG).post(config);
                                    }else{
                                        LiveEventBus.get(HomeFragment.EVENT_UPDATE_CONFIG).post(config);
                                    }
                                    finish();
                                }

                                @Override
                                public void onError(@NonNull Throwable e) {
                                    Toast.makeText(IniEditActivity.this, e.getMessage(), Toast.LENGTH_SHORT).show();

                                }
                            });
                })
                .show();
        initSaveDialogViews(saveDialog);
    }

    private void initSaveDialogViews(MaterialDialog dialog) {
        View customView = dialog.getCustomView();
        if (customView == null) {
            return;
        }
        EditText etName = customView.findViewById(R.id.et_config_name);
        Spinner spFormat = customView.findViewById(R.id.sp_config_format);

        etName.setText(TextUtils.isEmpty(config.getName()) ? "" : config.getName());

        String[] labels = new String[]{
                getString(R.string.config_format_ini),
                getString(R.string.config_format_toml),
                getString(R.string.config_format_yaml),
                getString(R.string.config_format_json)
        };
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spFormat.setAdapter(adapter);

        int index = getFormatIndex(config.getFormat());
        spFormat.setSelection(index);
    }

    private int getFormatIndex(String format) {
        String f = normalizeFormat(format);
        for (int i = 0; i < SUPPORTED_FORMATS.length; i++) {
            if (SUPPORTED_FORMATS[i].equals(f)) {
                return i;
            }
        }
        return 1;
    }

    private String getSelectedFormat(Spinner spinner) {
        int idx = spinner.getSelectedItemPosition();
        if (idx < 0 || idx >= SUPPORTED_FORMATS.length) {
            return "toml";
        }
        return SUPPORTED_FORMATS[idx];
    }

    private String normalizeFormat(String format) {
        if (format == null) {
            return "toml";
        }
        String f = format.trim().toLowerCase();
        if ("yml".equals(f)) {
            return "yaml";
        }
        if ("ini".equals(f) || "toml".equals(f) || "yaml".equals(f) || "json".equals(f)) {
            return f;
        }
        return "toml";
    }

    private String normalizeConfigName(String name) {
        return TextUtils.isEmpty(name) ? getString(R.string.noName) : name.trim();
    }

    private void showTlsConfigDialog() {
        String format = config != null ? config.getFormat() : "toml";
        String cfg = editText.getText();
        currentTlsHelper = TlsConfigHelper.parseFromConfig(cfg, format);

        currentTlsDialog = new MaterialDialog.Builder(this)
                .title(R.string.tls_config_title)
                .canceledOnTouchOutside(false)
                .autoDismiss(false)
                .negativeText(R.string.cancel)
                .positiveText(R.string.tls_apply)
                .onNegative((dialog, which) -> {
                    currentTlsHelper = null;
                    dialog.dismiss();
                })
                .customView(R.layout.dialog_tls_config, false)
                .onPositive((dialog, which) -> {
                    applyTlsConfig();
                })
                .show();

        initTlsDialogViews();
    }

    private void initTlsDialogViews() {
        View customView = currentTlsDialog.getCustomView();
        if (customView == null) return;

        SwitchCompat switchEnable = customView.findViewById(R.id.switch_tls_enable);
        TextView tvCertPath = customView.findViewById(R.id.tv_cert_file_path);
        TextView tvKeyPath = customView.findViewById(R.id.tv_key_file_path);
        TextView tvCaPath = customView.findViewById(R.id.tv_ca_file_path);

        switchEnable.setChecked(currentTlsHelper.enable);
        tvCertPath.setText(currentTlsHelper.certFilePath != null ? currentTlsHelper.certFilePath : "");
        tvKeyPath.setText(currentTlsHelper.keyFilePath != null ? currentTlsHelper.keyFilePath : "");
        tvCaPath.setText(currentTlsHelper.trustedCaFilePath != null ? currentTlsHelper.trustedCaFilePath : "");

        // File select buttons
        customView.findViewById(R.id.btn_cert_select).setOnClickListener(v -> openFilePicker(REQUEST_CODE_CERT_FILE));
        customView.findViewById(R.id.btn_key_select).setOnClickListener(v -> openFilePicker(REQUEST_CODE_KEY_FILE));
        customView.findViewById(R.id.btn_ca_select).setOnClickListener(v -> openFilePicker(REQUEST_CODE_CA_FILE));

        // Clear buttons
        customView.findViewById(R.id.btn_cert_clear).setOnClickListener(v -> {
            currentTlsHelper.certFilePath = null;
            tvCertPath.setText("");
        });
        customView.findViewById(R.id.btn_key_clear).setOnClickListener(v -> {
            currentTlsHelper.keyFilePath = null;
            tvKeyPath.setText("");
        });
        customView.findViewById(R.id.btn_ca_clear).setOnClickListener(v -> {
            currentTlsHelper.trustedCaFilePath = null;
            tvCaPath.setText("");
        });
    }
    
    private void openFilePicker(int requestCode) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent, requestCode);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (currentTlsHelper == null || currentTlsDialog == null) return;

        Uri uri = data.getData();
        // Take persistable permission so we can read the file later
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {}

        String configUid = config.getUid();
        View customView = currentTlsDialog.getCustomView();
        if (customView == null) return;

        String copiedPath = null;
        TextView tvPath = null;

        if (requestCode == REQUEST_CODE_CERT_FILE) {
            copiedPath = TlsConfigHelper.copyCertFile(this, uri, configUid, TlsConfigHelper.getCertFileName());
            if (copiedPath != null) {
                currentTlsHelper.certFilePath = copiedPath;
                tvPath = customView.findViewById(R.id.tv_cert_file_path);
            }
        } else if (requestCode == REQUEST_CODE_KEY_FILE) {
            copiedPath = TlsConfigHelper.copyCertFile(this, uri, configUid, TlsConfigHelper.getKeyFileName());
            if (copiedPath != null) {
                currentTlsHelper.keyFilePath = copiedPath;
                tvPath = customView.findViewById(R.id.tv_key_file_path);
            }
        } else if (requestCode == REQUEST_CODE_CA_FILE) {
            copiedPath = TlsConfigHelper.copyCertFile(this, uri, configUid, TlsConfigHelper.getCaFileName());
            if (copiedPath != null) {
                currentTlsHelper.trustedCaFilePath = copiedPath;
                tvPath = customView.findViewById(R.id.tv_ca_file_path);
            }
        }

        if (copiedPath != null && tvPath != null) {
            tvPath.setText(copiedPath);
            Toast.makeText(this, R.string.tls_file_copied, Toast.LENGTH_SHORT).show();
        } else if (copiedPath == null && (requestCode == REQUEST_CODE_CERT_FILE
                || requestCode == REQUEST_CODE_KEY_FILE
                || requestCode == REQUEST_CODE_CA_FILE)) {
            Toast.makeText(this, R.string.tls_file_copy_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void applyTlsConfig() {
        if (currentTlsHelper == null) return;

        View customView = currentTlsDialog.getCustomView();
        if (customView != null) {
            SwitchCompat switchEnable = customView.findViewById(R.id.switch_tls_enable);
            currentTlsHelper.enable = switchEnable.isChecked();
        }

        // Validate: cert and key must be both set or both empty
        boolean hasCert = currentTlsHelper.certFilePath != null && !currentTlsHelper.certFilePath.isEmpty();
        boolean hasKey = currentTlsHelper.keyFilePath != null && !currentTlsHelper.keyFilePath.isEmpty();
        if (hasCert != hasKey) {
            Toast.makeText(this, R.string.tls_need_cert_and_key, Toast.LENGTH_SHORT).show();
            return;
        }

        String format = config != null ? config.getFormat() : "toml";
        String currentCfg = editText.getText();
        String newCfg = currentTlsHelper.applyToConfig(currentCfg, format);
        editText.setText(newCfg, 1);

        Toast.makeText(this, R.string.tls_applied, Toast.LENGTH_SHORT).show();
        currentTlsHelper = null;
        currentTlsDialog.dismiss();
    }


    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.activity_add_text, menu);
        return true;
    }

    /**
     * 从配置内容推断格式类型
     */
    private String inferFormatFromContent(String content) {
        if (content == null || content.trim().isEmpty()) {
            return "toml";
        }
        
        String trimmed = content.trim();
        
        // JSON格式：以{或[开头
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return "json";
        }
        
        // YAML格式：通常包含冒号和缩进，且以key: value形式
        if (trimmed.contains(":") && !trimmed.contains("=") && !trimmed.startsWith("[")) {
            // 检查是否是YAML格式（包含缩进和冒号）
            String[] lines = trimmed.split("\n");
            boolean hasYamlIndent = false;
            for (String line : lines) {
                if (line.matches("^\\s+[a-zA-Z_][a-zA-Z0-9_]*:.*")) {
                    hasYamlIndent = true;
                    break;
                }
            }
            if (hasYamlIndent) {
                return "yaml";
            }
        }
        
        // TOML格式：包含[section]但格式不同于INI，或者包含[[数组]]
        if (trimmed.contains("[[") || (trimmed.contains("[") && trimmed.contains("=") && !trimmed.contains("[common]"))) {
            // 检查是否是TOML（通常有[section]但没有[common]这样的INI风格）
            if (trimmed.contains("=") && (trimmed.contains("\"") || trimmed.contains("[[") || trimmed.contains("serverAddr"))) {
                return "toml";
            }
        }
        
        // 无法确定时默认 toml
        return "toml";
    }
}
