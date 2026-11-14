package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.SwiftBlack
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftTextGrey
import com.example.ui.theme.animPopIn
import com.example.ui.theme.btnBounce

@Composable
fun ThemePreferenceScreen(
    viewModel: SwiftMainViewModel,
    onContinue: () -> Unit
) {
    var selectedDark by remember { mutableStateOf(viewModel.isDarkTheme.value) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SwiftBlack)
            .padding(horizontal = 24.dp, vertical = 36.dp)
            .testTag("theme_preference_screen")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
        ) {
            Text(
                text = "What theme do you prefer?",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "You can change this anytime in Settings.",
                fontSize = 13.sp,
                color = SwiftTextGrey,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(48.dp))

            // Two circular selectors
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                // Light option
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable {
                            selectedDark = false
                            viewModel.setTheme(false)
                        }
                        .padding(16.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(110.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .border(
                                BorderStroke(
                                    if (!selectedDark) 3.dp else 1.dp,
                                    if (!selectedDark) Color.White else SwiftDarkBorder
                                ),
                                CircleShape
                            )
                            .animPopIn()
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Light",
                        color = Color.White,
                        fontWeight = if (!selectedDark) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 15.sp
                    )
                }

                Spacer(modifier = Modifier.width(28.dp))

                // Dark option
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable {
                            selectedDark = true
                            viewModel.setTheme(true)
                        }
                        .padding(16.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(110.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF141518))
                            .border(
                                BorderStroke(
                                    if (selectedDark) 3.dp else 1.dp,
                                    if (selectedDark) Color.White else SwiftDarkBorder
                                ),
                                CircleShape
                            )
                            .animPopIn(delayMillis = 80)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Dark",
                        color = Color.White,
                        fontWeight = if (selectedDark) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 15.sp
                    )
                }
            }
        }

        Button(
            onClick = onContinue,
            colors = ButtonDefaults.buttonColors(
                containerColor = SwiftDarkSurface,
                contentColor = Color.White
            ),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, SwiftDarkBorder),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(52.dp)
                .btnBounce()
                .testTag("theme_continue_button")
        ) {
            Text("Continue", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
    }
}

@Composable
fun SourceSurveyScreen(
    onFinished: () -> Unit
) {
    val options = listOf("TikTok", "YouTube", "Facebook", "A friend told me", "Somewhere else")
    var selectedOption by remember { mutableStateOf("TikTok") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SwiftBlack)
            .padding(horizontal = 24.dp, vertical = 36.dp)
            .testTag("source_survey_screen")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
        ) {
            Text(
                text = "How did you find us?",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Pick one, it helps us a lot.",
                fontSize = 13.sp,
                color = SwiftTextGrey,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(36.dp))

            // Options list
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                options.forEach { option ->
                    val isSelected = option == selectedOption
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SwiftDarkSurface)
                            .border(
                                BorderStroke(
                                    if (isSelected) 1.5.dp else 1.dp,
                                    if (isSelected) Color.White else SwiftDarkBorder
                                ),
                                RoundedCornerShape(14.dp)
                            )
                            .clickable { selectedOption = option }
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .btnBounce()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = option,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f)
                            )
                            RadioButton(
                                selected = isSelected,
                                onClick = { selectedOption = option },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = Color.White,
                                    unselectedColor = SwiftDarkBorder
                                )
                            )
                        }
                    }
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            Button(
                onClick = onFinished,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SwiftDarkSurface,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, SwiftDarkBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .btnBounce()
                    .testTag("survey_continue_button")
            ) {
                Text("Continue", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }

            Spacer(modifier = Modifier.height(10.dp))

            TextButton(
                onClick = onFinished,
                modifier = Modifier.btnBounce()
            ) {
                Text("Skip", color = SwiftTextGrey, fontSize = 14.sp)
            }
        }
    }
}
