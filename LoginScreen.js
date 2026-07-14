import React from 'react';
import { View, Text, TouchableOpacity, Image, StyleSheet, Alert } from 'react-native';

// 【关键】这里指向你截图里那个真实的文件名
const LOGIN_BG = require('./assets/images/screen_login.jpg');

export default function LoginScreen({ onLoginSuccess }) {

  const handleLogin = () => {
    // 点击登录后的逻辑
    Alert.alert('提示', '登录成功！即将进入...');

    if (onLoginSuccess) {
      onLoginSuccess();
    }
  };

  return (
    <View style={styles.container}>
      {/* 背景图片 */}
      <Image source={LOGIN_BG} style={styles.backgroundImage} />

      {/* 内容层 */}
      <View style={styles.contentContainer}>
        <Text style={styles.title}>AI 翻唱助手</Text>
        <Text style={styles.subtitle}>开启你的音乐之旅</Text>

        {/* 登录按钮 */}
        <TouchableOpacity style={styles.loginButton} onPress={handleLogin}>
          <Text style={styles.buttonText}>立即登录</Text>
        </TouchableOpacity>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  backgroundImage: {
    position: 'absolute',
    top: 0,
    left: 0,
    width: '100%',
    height: '100%',
    resizeMode: 'cover', // 让图片铺满屏幕
  },
  contentContainer: {
    flex: 1,
    justifyContent: 'flex-end', // 内容靠下显示
    alignItems: 'center',
    paddingBottom: 100, // 距离底部一点距离
    backgroundColor: 'rgba(0,0,0,0.3)', // 加一层淡淡的黑色遮罩，让文字更清晰
  },
  title: {
    fontSize: 36,
    fontWeight: 'bold',
    color: '#fff',
    marginBottom: 10,
    textShadowColor: 'rgba(0, 0, 0, 0.75)',
    textShadowOffset: {width: -1, height: 1},
    textShadowRadius: 10
  },
  subtitle: {
    fontSize: 18,
    color: '#eee',
    marginBottom: 40,
  },
  loginButton: {
    backgroundColor: '#007AFF', // 蓝色按钮
    paddingVertical: 15,
    paddingHorizontal: 60,
    borderRadius: 30,
  },
  buttonText: {
    color: '#fff',
    fontSize: 18,
    fontWeight: 'bold',
  },
});