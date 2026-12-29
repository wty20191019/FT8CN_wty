package com.bg7yoz.ft8cn.ui;
/**
 * 通联纪录的主界面。
 *
 * @author BGY70Z
 * @date 2023-03-20
 */

import static android.widget.AbsListView.OnScrollListener.SCROLL_STATE_IDLE;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Observer;
import androidx.navigation.fragment.NavHostFragment;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bg7yoz.ft8cn.GeneralVariables;
import com.bg7yoz.ft8cn.MainViewModel;
import com.bg7yoz.ft8cn.R;
import com.bg7yoz.ft8cn.log.ShareLogs;
import com.bg7yoz.ft8cn.databinding.FragmentLogBinding;
import com.bg7yoz.ft8cn.grid_tracker.GridTrackerMainActivity;
import com.bg7yoz.ft8cn.html.LogHttpServer;
import com.bg7yoz.ft8cn.log.LogCallsignAdapter;
import com.bg7yoz.ft8cn.log.LogQSLAdapter;
import com.bg7yoz.ft8cn.log.LoTWService;
import com.bg7yoz.ft8cn.log.LoTWTq8Signer;
import com.bg7yoz.ft8cn.log.OnQueryQSLCallsign;
import com.bg7yoz.ft8cn.log.OnQueryQSLRecordCallsign;
import com.bg7yoz.ft8cn.log.QSLCallsignRecord;
import com.bg7yoz.ft8cn.log.QSLCommentUtil;
import com.bg7yoz.ft8cn.log.QSLRecordStr;
import com.bg7yoz.ft8cn.log.OnShareLogEvents;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;


public class LogFragment extends Fragment {
    private static final String TAG = "LogFragment";
    private FragmentLogBinding binding;
    private MainViewModel mainViewModel;

    private LogCallsignAdapter logCallsignAdapter;
    private LogQSLAdapter logQSLAdapter;
    private boolean loading = false;//防止滑动触发多次查询
    private int lastItemPosition;
    private ShareLogsProgressDialog dialog = null;//生成共享log的对话框

    private static final int REQUEST_LOTW_CERT = 1001;
    private AlertDialog lotwDialog;
    private TextView lotwCertPathView;
    private EditText lotwCertPasswordEdit;
    private File lotwCertFile;


    public LogFragment() {
        // Required empty public constructor
    }




    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mainViewModel = MainViewModel.getInstance(this);

    }

    @SuppressLint({"DefaultLocale", "NotifyDataSetChanged"})
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        binding = FragmentLogBinding.inflate(getLayoutInflater());

        logCallsignAdapter = new LogCallsignAdapter(requireContext(), mainViewModel);
        logQSLAdapter = new LogQSLAdapter(requireContext(), mainViewModel);
        binding.logRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));


        setShowStyle();//设置显模式


        initRecyclerViewAction();//设置列表滑动动作


        //设置显示统计页面按钮
        binding.countImageButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showCountFragment();
            }
        });

        binding.inputMycallEdit.setText(mainViewModel.queryKey);
        queryByCallsign(mainViewModel.queryKey, 0);

        mainViewModel.mutableQueryFilter.observe(getViewLifecycleOwner(), new Observer<Integer>() {
            @Override
            public void onChanged(Integer integer) {
                queryByCallsign(mainViewModel.queryKey, 0);
            }
        });

        //输入条件监听
        binding.inputMycallEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence charSequence, int i, int i1, int i2) {

            }

            @Override
            public void onTextChanged(CharSequence charSequence, int i, int i1, int i2) {

            }

            @Override
            public void afterTextChanged(Editable editable) {
                mainViewModel.queryKey = editable.toString();
                queryByCallsign(mainViewModel.queryKey, 0);
            }
        });

        //过滤条件按钮
        binding.filterImageButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                new FilterDialog(requireContext(), mainViewModel).show();
            }
        });

        //导出按钮
        binding.exportImageButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (getLocalIp() == null) {
                    new HelpDialog(requireContext(), requireActivity()
                            , GeneralVariables.getStringFromResource(R.string.export_null)
                            , false).show();
                } else {
                    new HelpDialog(requireContext(), requireActivity()
                            , String.format(GeneralVariables.getStringFromResource(R.string.export_info)
                            , getLocalIp(), LogHttpServer.DEFAULT_PORT)
                            , false).show();
                }

            }
        });

        //分享日志按钮
        binding.shareLogImageButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                buildShareLogs();
            }
        });

        //LoTW上传按钮：上传当前筛选条件下尚未上传的日志
        binding.lotwUploadImageButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                requestLotwUploadForQuery();
            }
        });

        binding.logViewStyleimageButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                mainViewModel.logListShowCallsign = !mainViewModel.logListShowCallsign;
                setShowStyle();
                queryByCallsign(binding.inputMycallEdit.getText().toString(), 0);//偏移量0，就是重新查询
            }
        });

        //定位按钮的动作
        binding.locationInMapImageButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                Intent intent = new Intent(requireContext(), GridTrackerMainActivity.class);
                intent.putExtra("qslAll", mainViewModel.queryKey);
                intent.putExtra("queryFilter", mainViewModel.queryFilter);
                startActivity(intent);
            }
        });

        //判断生成共享log文件的工作线程还在，如果在，就显示对话框
        if (Boolean.TRUE.equals(mainViewModel.mutableShareRunning.getValue())) {
            showShareDialog();
        }

        return binding.getRoot();
    }


    /**
     * 显示生成log的对话框
     */
    private void showShareDialog() {
        mainViewModel.mutableShareRunning.setValue(true);
        dialog = new ShareLogsProgressDialog(
                binding.getRoot().getContext()
                , mainViewModel,false);

        dialog.show();
        mainViewModel.mutableSharePosition.postValue(0);
        mainViewModel.mutableShareInfo.postValue("");
        mainViewModel.mutableShareCount.postValue(0);
    }


    /**
     * 创建共享日志的数据文件
     */
    private void buildShareLogs() {

        //先显示生成log的对话框
        showShareDialog();

        new Thread(new Runnable() {
            @Override
            public void run() {

                File adiFile = GeneralVariables.writeToTempFile(requireContext()
                        , "FT8CN"
                        , ".txt"
                        , "");


                new ShareLogs().doShareLogs(requireContext(), adiFile
                        , GeneralVariables.getStringFromResource(R.string.share_logs)
                        , mainViewModel.databaseOpr.getDb()
                        , mainViewModel.queryKey
                        , mainViewModel.queryFilter
                        , adiFile
                        , false
                        , new OnShareLogEvents() {
                            @Override
                            public void onPreparing(String info) {
                                mainViewModel.mutableShareInfo.postValue(info);
                            }

                            @Override
                            public void onShareStart(int count, String info) {
                                mainViewModel.mutableSharePosition.postValue(0);
                                mainViewModel.mutableShareInfo.postValue(info);
                                mainViewModel.mutableShareRunning.postValue(true);
                                mainViewModel.mutableShareCount.postValue(count);
                            }

                            @Override
                            public boolean onShareProgress(int count, int position, String info) {
                                mainViewModel.mutableSharePosition.postValue(position);
                                mainViewModel.mutableShareInfo.postValue(info);
                                mainViewModel.mutableShareCount.postValue(count);
                                return Boolean.TRUE.equals(mainViewModel.mutableShareRunning.getValue());
                            }

                            @Override
                            public void afterGet(int count, String info) {
                                mainViewModel.mutableShareInfo.postValue(info);
                                mainViewModel.mutableShareRunning.postValue(false);
                            }

                            @Override
                            public void onShareFailed(String info) {
                                mainViewModel.mutableShareInfo.postValue(info);
                            }
                        });
            }
        }).start();
    }

    /**
     * 弹出菜单选项
     *
     * @param item item
     * @return item
     */
    @Override
    public boolean onContextItemSelected(@NonNull MenuItem item) {
        int position = (Integer) item.getActionView().getTag();
        if (!mainViewModel.logListShowCallsign) {
            switch (item.getItemId()) {
                case 0:
                    logQSLAdapter.setRecordIsQSL(position, false);
                    logQSLAdapter.notifyItemChanged(position);
                    break;
                case 1:
                    logQSLAdapter.setRecordIsQSL(position, true);
                    logQSLAdapter.notifyItemChanged(position);
                    break;
                case 2:
                    showQrzFragment(logQSLAdapter.getRecord(position).getCall());
                    break;
                case 3:
                    Intent intent = new Intent(requireContext(), GridTrackerMainActivity.class);
                    intent.putExtra("qslList", logQSLAdapter.getRecord(position));
                    startActivity(intent);
                    break;
                case 4:
                    showEditQSLDialog(logQSLAdapter.getRecord(position), position);
                    break;
                case 5: {
                    ArrayList<QSLRecordStr> one = new ArrayList<>();
                    one.add(logQSLAdapter.getRecord(position));
                    showLotwUploadDialog(one);
                }
                    break;

            }
        } else {
            if (item.getItemId() == 2) {
                showQrzFragment(logCallsignAdapter.getRecord(position).getCallsign());
            }
        }

        return super.onContextItemSelected(item);
    }

//    private boolean itemIsOnScreen(View view) {
//        if (view != null) {
//            int width = view.getWidth();
//            int height = view.getHeight();
//            Rect rect = new Rect(0, 0, width, height);
//            return view.getLocalVisibleRect(rect);
//        }
//        return false;
//    }

    private void loadQueryData() {
        if ((!loading)) {
            if (mainViewModel.logListShowCallsign) {
                queryByCallsign(mainViewModel.queryKey, logCallsignAdapter.getItemCount());
            } else {
                queryByCallsign(mainViewModel.queryKey, logQSLAdapter.getItemCount());
            }
        }
    }

    /**
     * 设置列表滑动动作
     */
    private void initRecyclerViewAction() {

        binding.logRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                super.onScrollStateChanged(recyclerView, newState);

                int itemCount;
                if (mainViewModel.logListShowCallsign) {
                    itemCount = logCallsignAdapter.getItemCount();
                } else {
                    itemCount = logQSLAdapter.getItemCount();
                }
                if (newState == SCROLL_STATE_IDLE &&
                        lastItemPosition == itemCount) {
                    loadQueryData();

                }
            }

            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                RecyclerView.LayoutManager layoutManager = recyclerView.getLayoutManager();
                if (layoutManager instanceof LinearLayoutManager) {
                    LinearLayoutManager manager = (LinearLayoutManager) layoutManager;
                    int firstVisibleItem = manager.findFirstVisibleItemPosition();
                    int l = manager.findLastCompletelyVisibleItemPosition();
                    lastItemPosition = firstVisibleItem + (l - firstVisibleItem) + 1;
                }
            }
        });

        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.ANIMATION_TYPE_DRAG
                , ItemTouchHelper.END | ItemTouchHelper.START) {
            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView
                    , @NonNull RecyclerView.ViewHolder viewHolder
                    , @NonNull RecyclerView.ViewHolder target) {
                return false;
            }

            @SuppressLint("NotifyDataSetChanged")
            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
                if (direction == ItemTouchHelper.END) {
                    //做一个是否删除确认对话框
                    AlertDialog.Builder builder = new AlertDialog.Builder(requireContext());
                    builder.setIcon(null);
                    builder.setTitle(GeneralVariables.getStringFromResource(R.string.delete_confirmation));
                    builder.setMessage(GeneralVariables.getStringFromResource(R.string.are_you_sure_delete));
                    builder.setPositiveButton(GeneralVariables.getStringFromResource(R.string.ok_confirmed)
                            , new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialogInterface, int i) {
                                    logQSLAdapter.deleteRecord(viewHolder.getAdapterPosition());//删除日志
                                    logQSLAdapter.notifyItemRemoved(viewHolder.getAdapterPosition());
                                }
                            });
                    builder.setOnCancelListener(new DialogInterface.OnCancelListener() {
                        @Override
                        public void onCancel(DialogInterface dialogInterface) {
                            logQSLAdapter.notifyDataSetChanged();
                        }
                    });
                    builder.setNegativeButton(GeneralVariables.getStringFromResource(R.string.cancel)
                            , new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialogInterface, int i) {
                                    logQSLAdapter.notifyDataSetChanged();
                                }
                            }).show();

                }

                if (direction == ItemTouchHelper.START) {
                    logQSLAdapter.setRecordIsQSL(viewHolder.getAdapterPosition()
                            , !logQSLAdapter.getRecord(viewHolder.getAdapterPosition()).isQSL);
                    logQSLAdapter.notifyItemChanged(viewHolder.getAdapterPosition());
                }
            }

            //判断列表格式，呼号列表
            @Override
            public int getMovementFlags(@NonNull RecyclerView recyclerView
                    , @NonNull RecyclerView.ViewHolder viewHolder) {
                int swipeFlag;
                if (mainViewModel.logListShowCallsign) {
                    swipeFlag = 0;
                } else {
                    swipeFlag = ItemTouchHelper.START | ItemTouchHelper.END;
                }
                return makeMovementFlags(0, swipeFlag);
            }

            //制作删除背景的图标显示
            final Drawable delIcon = ContextCompat.getDrawable(requireActivity()
                    , R.drawable.log_item_delete_icon);
            final Drawable qslIcon = ContextCompat.getDrawable(requireActivity()
                    , R.drawable.ic_baseline_library_add_check_24);
            final Drawable background = new ColorDrawable(Color.LTGRAY);

            @Override
            public void onChildDraw(@NonNull Canvas c, @NonNull RecyclerView recyclerView
                    , @NonNull RecyclerView.ViewHolder viewHolder, float dX, float dY
                    , int actionState, boolean isCurrentlyActive) {
                super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive);
                Drawable icon;
                View itemView = viewHolder.itemView;
                if (dX > 0) {
                    icon = delIcon;
                } else {
                    icon = qslIcon;
                }

                int iconMargin = (itemView.getHeight() - icon.getIntrinsicHeight()) / 2;
                int iconLeft, iconRight, iconTop, iconBottom;
                int backTop, backBottom, backLeft, backRight;
                backTop = itemView.getTop();
                backBottom = itemView.getBottom();
                iconTop = itemView.getTop() + (itemView.getHeight() - icon.getIntrinsicHeight()) / 2;
                iconBottom = iconTop + icon.getIntrinsicHeight();
                if (dX > 0) {
                    backLeft = itemView.getLeft();
                    backRight = itemView.getLeft() + (int) dX;
                    background.setBounds(backLeft, backTop, backRight, backBottom);
                    iconLeft = itemView.getLeft() + iconMargin;
                    iconRight = iconLeft + icon.getIntrinsicWidth();
                    icon.setBounds(iconLeft, iconTop, iconRight, iconBottom);
                } else if (dX < 0) {
                    backRight = itemView.getRight();
                    backLeft = itemView.getRight() + (int) dX;
                    background.setBounds(backLeft, backTop, backRight, backBottom);
                    iconRight = itemView.getRight() - iconMargin;
                    iconLeft = iconRight - icon.getIntrinsicWidth();
                    icon.setBounds(iconLeft, iconTop, iconRight, iconBottom);
                } else {
                    background.setBounds(0, 0, 0, 0);
                    icon.setBounds(0, 0, 0, 0);
                }
                background.draw(c);
                icon.draw(c);

            }
        }).attachToRecyclerView(binding.logRecyclerView);
    }


    /**
     * 设置显示模式。通联的呼号和日志两种表现方式
     */
    @SuppressLint("NotifyDataSetChanged")
    private void setShowStyle() {

        if (mainViewModel.logListShowCallsign) {
            binding.logViewStyleimageButton.setImageResource(R.drawable.ic_baseline_assignment_ind_24);
            binding.logRecyclerView.setAdapter(logCallsignAdapter);
            logCallsignAdapter.notifyDataSetChanged();
            binding.locationInMapImageButton.setVisibility(View.GONE);//隐藏定位按钮
        } else {
            binding.logViewStyleimageButton.setImageResource(R.drawable.ic_baseline_assignment_24);
            binding.logRecyclerView.setAdapter(logQSLAdapter);
            logQSLAdapter.notifyDataSetChanged();
            binding.locationInMapImageButton.setVisibility(View.VISIBLE);//显示定位按钮
        }

    }

    /**
     * 查询日志
     *
     * @param callsign 呼号
     */
    private void queryByCallsign(String callsign, int offset) {
        loading = true;//开始读数据
        //分两种查询
        if (mainViewModel.logListShowCallsign) {
            if (offset == 0) {//说明是新增记录
                logCallsignAdapter.clearRecords();//清空记录
            }

            mainViewModel.databaseOpr.getQSLCallsignsByCallsign(false, offset, callsign, mainViewModel.queryFilter
                    , new OnQueryQSLCallsign() {
                        @Override
                        public void afterQuery(ArrayList<QSLCallsignRecord> records) {
                            requireActivity().runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    logCallsignAdapter.setQSLCallsignList(records);
                                    loading = false;
                                }
                            });
                        }
                    });
        } else {
            if (offset == 0) {//说明是新增记录
                logQSLAdapter.clearRecords();
            }
            mainViewModel.databaseOpr.getQSLRecordByCallsign(false, offset, callsign, mainViewModel.queryFilter
                    , new OnQueryQSLRecordCallsign() {
                        @Override
                        public void afterQuery(ArrayList<QSLRecordStr> records) {
                            requireActivity().runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    logQSLAdapter.setQSLList(records);
                                    loading = false;
                                }
                            });
                        }
                    });

        }
    }


    /**
     * 显示统计页面
     */
    private void showCountFragment() {
        //用于Fragment的导航。
        NavHostFragment navHostFragment = (NavHostFragment) requireActivity()
                .getSupportFragmentManager().findFragmentById(R.id.fragmentContainerView);
        assert navHostFragment != null;//断言不为空
        navHostFragment.getNavController().navigate(R.id.countFragment);
    }

    /**
     * 显示QRZ查询界面
     *
     * @param callsign 呼号
     */
    private void showQrzFragment(String callsign) {
        NavHostFragment navHostFragment = (NavHostFragment) requireActivity()
                .getSupportFragmentManager().findFragmentById(R.id.fragmentContainerView);
        assert navHostFragment != null;//断言不为空
        Bundle bundle = new Bundle();
        bundle.putString(QRZ_Fragment.CALLSIGN_PARAM, callsign);
        navHostFragment.getNavController().navigate(R.id.QRZ_Fragment, bundle);
    }


    /**
     * 获取本机IP地址
     *
     * @return IP 地址
     */
    @Nullable
    private String getLocalIp() {
        WifiManager wifiManager = (WifiManager) requireContext().getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
        WifiInfo wifiInfo = wifiManager.getConnectionInfo();
        int ipAddress = wifiInfo.getIpAddress();
        if (ipAddress == 0) {
            return null;
        }
        return ((ipAddress & 0xff) + "." + (ipAddress >> 8 & 0xff) + "." + (ipAddress >> 16 & 0xff)
                + "." + (ipAddress >> 24 & 0xff));
    }

    private static String[] splitDateTime(String combined) {
        String date = "";
        String time = "";
        if (combined != null) {
            String s = combined.trim();
            int sep = s.indexOf('-');
            if (sep > 0) {
                date = s.substring(0, sep).trim();
                time = s.substring(sep + 1).trim();
            } else if (s.length() > 8) {
                date = s.substring(0, 8).trim();
                time = s.substring(8).trim();
            } else {
                date = s;
            }
        }
        return new String[]{date, time};
    }

    /**
     * 弹出编辑日志对话框，保存时在备注末尾追加“手动修改 + 时间”
     */
    private void showEditQSLDialog(final QSLRecordStr record, final int position) {
        View view = LayoutInflater.from(requireContext())
                .inflate(R.layout.dialog_edit_qsl, null);
        final EditText call = (EditText) view.findViewById(R.id.editQSLCall);
        final EditText grid = (EditText) view.findViewById(R.id.editQSLGrid);
        final EditText mode = (EditText) view.findViewById(R.id.editQSLMode);
        final EditText rstSent = (EditText) view.findViewById(R.id.editQSLRstSent);
        final EditText rstRcvd = (EditText) view.findViewById(R.id.editQSLRstRcvd);
        final EditText qsoDate = (EditText) view.findViewById(R.id.editQSLQsoDate);
        final EditText timeOn = (EditText) view.findViewById(R.id.editQSLTimeOn);
        final EditText qsoDateOff = (EditText) view.findViewById(R.id.editQSLQsoDateOff);
        final EditText timeOff = (EditText) view.findViewById(R.id.editQSLTimeOff);
        final EditText band = (EditText) view.findViewById(R.id.editQSLBand);
        final EditText freq = (EditText) view.findViewById(R.id.editQSLFreq);
        final EditText stationCall = (EditText) view.findViewById(R.id.editQSLStationCall);
        final EditText myGrid = (EditText) view.findViewById(R.id.editQSLMyGrid);
        final EditText comment = (EditText) view.findViewById(R.id.editQSLComment);

        String[] on = splitDateTime(record.getTime_on());
        String[] off = splitDateTime(record.getTime_off());
        call.setText(record.getCall());
        grid.setText(record.getGridsquare());
        mode.setText(record.getMode());
        rstSent.setText(record.getRst_sent());
        rstRcvd.setText(record.getRst_rcvd());
        qsoDate.setText(on[0]);
        timeOn.setText(on[1]);
        qsoDateOff.setText(off[0]);
        timeOff.setText(off[1]);
        band.setText(record.getBand());
        freq.setText(record.getFreq());
        stationCall.setText(record.getStation_callsign());
        myGrid.setText(record.getMy_gridsquare());
        comment.setText(record.getComment());

        final AlertDialog dialog = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.edit_qsl_title)
                .setView(view)
                .setPositiveButton(R.string.ok_confirmed, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                String newCall = call.getText().toString().trim();
                                if (newCall.isEmpty()) {
                                    Toast.makeText(requireContext(),
                                            R.string.edit_qsl_call, Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                String date = qsoDate.getText().toString().trim();
                                String tOn = timeOn.getText().toString().trim();
                                String dateOff = qsoDateOff.getText().toString().trim();
                                String tOff = timeOff.getText().toString().trim();

                                record.setCall(newCall);
                                record.setGridsquare(grid.getText().toString().trim());
                                record.setMode(mode.getText().toString().trim());
                                record.setRst_sent(rstSent.getText().toString().trim());
                                record.setRst_rcvd(rstRcvd.getText().toString().trim());
                                record.setTime_on(date + "-" + tOn);
                                record.setTime_off(dateOff + "-" + tOff);
                                record.setBand(band.getText().toString().trim());
                                record.setFreq(freq.getText().toString().trim());
                                record.setStation_callsign(stationCall.getText().toString().trim());
                                record.setMy_gridsquare(myGrid.getText().toString().trim());
                                record.setComment(QSLCommentUtil.appendManualModify(
                                        comment.getText().toString()));
                                mainViewModel.databaseOpr.updateQSLRecord(record);
                                dialog.dismiss();
                                if (position >= 0 && position < logQSLAdapter.getItemCount()) {
                                    logQSLAdapter.notifyItemChanged(position);
                                }
                                queryByCallsign(mainViewModel.queryKey, 0);
                            }
                        });
            }
        });
        dialog.show();
    }

    private SharedPreferences lotwPrefs() {
        return requireContext().getSharedPreferences("lotw_config", Context.MODE_PRIVATE);
    }

    private void requestLotwUploadForQuery() {
        mainViewModel.databaseOpr.getQSLRecordByCallsign(true, 0, mainViewModel.queryKey,
                mainViewModel.queryFilter, new OnQueryQSLRecordCallsign() {
                    @Override
                    public void afterQuery(ArrayList<QSLRecordStr> records) {
                        final ArrayList<QSLRecordStr> pending = new ArrayList<>();
                        for (QSLRecordStr r : records) {
                            if (!r.isLotW_uploaded && !r.isLotW_QSL) pending.add(r);
                        }
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!isAdded()) return;
                                if (pending.isEmpty()) {
                                    Toast.makeText(requireContext(),
                                            R.string.lotw_upload_no_records,
                                            Toast.LENGTH_SHORT).show();
                                } else {
                                    showLotwUploadDialog(pending);
                                }
                            }
                        });
                    }
                });
    }

    /**
     * 弹出 LoTW 上传对话框：选择 .p12 证书、填写站点信息并上传
     */
    private void showLotwUploadDialog(final ArrayList<QSLRecordStr> records) {
        View view = LayoutInflater.from(requireContext())
                .inflate(R.layout.dialog_lotw_upload, null);
        Button selectCert = (Button) view.findViewById(R.id.lotwSelectCertButton);
        lotwCertPathView = (TextView) view.findViewById(R.id.lotwCertPathTextView);
        lotwCertPasswordEdit = (EditText) view.findViewById(R.id.lotwCertPasswordEdit);
        final EditText stationCall = (EditText) view.findViewById(R.id.lotwStationCallEdit);
        final EditText stationDxcc = (EditText) view.findViewById(R.id.lotwStationDxccEdit);
        final EditText stationGrid = (EditText) view.findViewById(R.id.lotwStationGridEdit);
        final EditText stationItuz = (EditText) view.findViewById(R.id.lotwStationItuzEdit);
        final EditText stationCqz = (EditText) view.findViewById(R.id.lotwStationCqzEdit);

        SharedPreferences prefs = lotwPrefs();
        String certPath = prefs.getString("cert_path", "");
        if (!certPath.isEmpty() && new File(certPath).isFile()) {
            lotwCertFile = new File(certPath);
            lotwCertPathView.setText(lotwCertFile.getName());
        } else {
            lotwCertFile = null;
            lotwCertPathView.setText(R.string.lotw_cert_none);
        }
        stationCall.setText(prefs.getString("station_call",
                records.isEmpty() ? "" : records.get(0).getStation_callsign()));
        stationDxcc.setText(prefs.getString("station_dxcc", ""));
        stationGrid.setText(prefs.getString("station_grid",
                records.isEmpty() ? "" : records.get(0).getMy_gridsquare()));
        stationItuz.setText(prefs.getString("station_ituz", ""));
        stationCqz.setText(prefs.getString("station_cqz", ""));
        lotwCertPasswordEdit.setText("");

        selectCert.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                startActivityForResult(intent, REQUEST_LOTW_CERT);
            }
        });

        lotwDialog = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.lotw_upload_title)
                .setView(view)
                .setPositiveButton(R.string.lotw_upload_button, null)
                .setNeutralButton(R.string.lotw_export_button, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        lotwDialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                lotwDialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                if (!checkLotwDialogInput()) return;
                                String password = lotwCertPasswordEdit.getText().toString();
                                LoTWTq8Signer.Station station = collectLotwStation(
                                        stationCall, stationDxcc, stationGrid,
                                        stationItuz, stationCqz);
                                lotwDialog.dismiss();
                                uploadRecordsToLotw(records, lotwCertFile, password, station);
                            }
                        });
                lotwDialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                if (!checkLotwDialogInput()) return;
                                String password = lotwCertPasswordEdit.getText().toString();
                                LoTWTq8Signer.Station station = collectLotwStation(
                                        stationCall, stationDxcc, stationGrid,
                                        stationItuz, stationCqz);
                                lotwDialog.dismiss();
                                exportTq8(records, lotwCertFile, password, station);
                            }
                        });
            }
        });
        lotwDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                lotwDialog = null;
                lotwCertPathView = null;
                lotwCertPasswordEdit = null;
            }
        });
        lotwDialog.show();
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_LOTW_CERT && resultCode == android.app.Activity.RESULT_OK
                && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                InputStream in = requireContext().getContentResolver().openInputStream(uri);
                if (in == null) throw new Exception("无法打开证书文件");
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                File dir = new File(requireContext().getFilesDir(), "lotw");
                if (!dir.exists()) dir.mkdirs();
                File out = new File(dir, "cert.p12");
                FileOutputStream fos = new FileOutputStream(out);
                fos.write(bos.toByteArray());
                fos.close();
                lotwCertFile = out;
                lotwPrefs().edit().putString("cert_path", out.getAbsolutePath()).apply();
                if (lotwCertPathView != null) lotwCertPathView.setText(out.getName());
                Toast.makeText(requireContext(), R.string.lotw_cert_select,
                        Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(requireContext(), e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private static byte[] readFileBytes(File file) throws Exception {
        FileInputStream in = new FileInputStream(file);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toByteArray();
    }

    private boolean checkLotwDialogInput() {
        if (lotwCertFile == null || !lotwCertFile.isFile()) {
            Toast.makeText(requireContext(), R.string.lotw_upload_need_cert,
                    Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    private LoTWTq8Signer.Station collectLotwStation(EditText stationCall,
                                                      EditText stationDxcc,
                                                      EditText stationGrid,
                                                      EditText stationItuz,
                                                      EditText stationCqz) {
        LoTWTq8Signer.Station station = new LoTWTq8Signer.Station();
        station.call = stationCall.getText().toString().trim();
        station.dxcc = stationDxcc.getText().toString().trim();
        station.grid = stationGrid.getText().toString().trim();
        station.ituz = stationItuz.getText().toString().trim();
        station.cqz = stationCqz.getText().toString().trim();
        lotwPrefs().edit()
                .putString("station_call", station.call)
                .putString("station_dxcc", station.dxcc)
                .putString("station_grid", station.grid)
                .putString("station_ituz", station.ituz)
                .putString("station_cqz", station.cqz)
                .apply();
        return station;
    }

    /**
     * 只导出 .tq8 文件，不直接上传 LoTW
     */
    private void exportTq8(final ArrayList<QSLRecordStr> records,
                           final File certFile, final String password,
                           final LoTWTq8Signer.Station station) {
        final ProgressDialog progress = new ProgressDialog(requireContext());
        progress.setMessage(GeneralVariables.getStringFromResource(R.string.lotw_upload_running));
        progress.setCancelable(false);
        progress.show();
        final Context appContext = requireContext().getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                File outFile = null;
                try {
                    byte[] p12 = readFileBytes(certFile);
                    LoTWTq8Signer.Result result = LoTWTq8Signer.buildTq8(
                            records, p12, password, station);
                    File dir = appContext.getExternalFilesDir(null);
                    if (dir == null) dir = appContext.getFilesDir();
                    if (!dir.exists()) dir.mkdirs();
                    String name = "FT8CN_LoTW_"
                            + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                            .format(new Date()) + ".tq8";
                    outFile = new File(dir, name);
                    FileOutputStream fos = new FileOutputStream(outFile);
                    fos.write(result.tq8);
                    fos.close();
                } catch (Throwable e) {
                    error = e.getMessage() == null ? e.toString() : e.getMessage();
                }
                final String finalError = error;
                final File finalFile = outFile;
                if (!isAdded()) return;
                requireActivity().runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!isAdded()) return;
                        if (progress.isShowing()) progress.dismiss();
                        if (finalFile != null) {
                            try {
                                Intent share = new Intent(Intent.ACTION_SEND);
                                Uri uri = FileProvider.getUriForFile(
                                        requireContext().getApplicationContext(),
                                        "com.bg7yoz.ft8cn.fileprovider", finalFile);
                                share.setType("application/octet-stream");
                                share.putExtra(Intent.EXTRA_STREAM, uri);
                                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                startActivity(Intent.createChooser(share,
                                        GeneralVariables.getStringFromResource(
                                                R.string.lotw_export_title)));
                            } catch (Exception e) {
                                Toast.makeText(requireContext(), finalFile.getAbsolutePath(),
                                        Toast.LENGTH_LONG).show();
                            }
                        } else {
                            Toast.makeText(requireContext(),
                                    String.format(Locale.US,
                                            GeneralVariables.getStringFromResource(
                                                    R.string.lotw_export_failed),
                                            finalError == null ? "" : finalError),
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    private void uploadRecordsToLotw(final ArrayList<QSLRecordStr> records,
                                     final File certFile, final String password,
                                     final LoTWTq8Signer.Station station) {
        final ProgressDialog progress = new ProgressDialog(requireContext());
        progress.setMessage(GeneralVariables.getStringFromResource(R.string.lotw_upload_running));
        progress.setCancelable(false);
        progress.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                int count = 0;
                boolean accepted = false;
                String message = "";
                try {
                    byte[] p12 = readFileBytes(certFile);
                    LoTWTq8Signer.Result signResult =
                            LoTWTq8Signer.buildTq8(records, p12, password, station);
                    count = signResult.count;
                    LoTWService.UploadResult uploadResult =
                            LoTWService.upload(signResult.tq8);
                    accepted = uploadResult.accepted;
                    message = uploadResult.message;
                    if (accepted) {
                        for (QSLRecordStr r : records) {
                            r.isLotW_uploaded = true;
                            mainViewModel.databaseOpr.setQSLTableLotWUploaded(true, r.id);
                        }
                    }
                } catch (Throwable e) {
                    error = e.getMessage() == null ? e.toString() : e.getMessage();
                }
                final String finalError = error;
                final boolean finalAccepted = accepted;
                final int finalCount = count;
                final String finalMessage = message;
                if (!isAdded()) return;
                requireActivity().runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!isAdded()) return;
                        if (progress.isShowing()) progress.dismiss();
                        if (finalAccepted) {
                            Toast.makeText(requireContext(),
                                    String.format(Locale.US,
                                            GeneralVariables.getStringFromResource(
                                                    R.string.lotw_upload_success),
                                            finalCount),
                                    Toast.LENGTH_LONG).show();
                            queryByCallsign(mainViewModel.queryKey, 0);
                        } else {
                            String reason = finalError != null ? finalError : finalMessage;
                            Toast.makeText(requireContext(),
                                    String.format(Locale.US,
                                            GeneralVariables.getStringFromResource(
                                                    R.string.lotw_upload_failed),
                                            reason == null ? "" : reason),
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    @Override
    public void onDestroyView() {
        if (lotwDialog != null) {
            lotwDialog.dismiss();
            lotwDialog = null;
        }
        if (binding != null) {
            binding.logRecyclerView.setAdapter(null);
        }
        logCallsignAdapter = null;
        logQSLAdapter = null;
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        //判断生成共享log线程是否还在工作，如果还在工作，要销毁对话框，防止出现not attached to window manager错误
        if (Boolean.TRUE.equals(mainViewModel.mutableShareRunning.getValue())) {
            if (dialog != null) {
                dialog.dismiss();
                dialog = null;
            }
        }

        super.onDestroy();
    }
}